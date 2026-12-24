package com.n33miaz.stats.capacity;

import com.github.benmanes.caffeine.cache.Cache;
import com.n33miaz.stats.GithubStatsApiApplication;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.SpringApplication;
import org.springframework.cache.CacheManager;
import org.springframework.context.ConfigurableApplicationContext;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Local capacity measurement. Starts a stub of the GitHub, WakaTime, ListenBrainz and Last.fm APIs on
 * localhost with fixed latencies and realistic payload sizes, starts the application in
 * this JVM pointed at the stub, and loads a typical card set for N made-up users. The
 * owner is a separate made-up user warmed at startup; usage limits are off unless the
 * {@code limit.user}, {@code limit.ip} and {@code limit.reserve} system properties set them.
 * {@code music.source} picks listenbrainz (default) or lastfm.
 * <p>
 * Complete, degraded, refused and failed responses are counted apart, and the latency covers
 * complete cards only. The run exits with 1 after the report when any response was not a
 * complete card; {@code -Dincomplete.allowed=true} accepts them, for runs that measure the limits.
 * <p>
 * Not a test: run it with {@code main} (see docs/capacity.md). Argument: number of users.
 */
public final class CapacityHarness {

    private static final String OWNER = "owner-demo";
    /** Values the stub returns and the cards show, so that a card without them is known to be degraded. */
    static final int COMMITS = 1234;
    static final String ALL_TIME = "1,234 hrs 5 mins";
    static final String DAY_TIME = "4 hrs";
    static final int REPO_COMMITS = 321;
    /** Repositories in the pins card of {@link #cardSet}. */
    static final int PINS = 3;

    private static final int CLIENT_CONCURRENCY = 32;
    private static final int WARM_ROUNDS = 3;
    private static final Duration STARTUP_TIMEOUT = Duration.ofMinutes(3);

    private final Map<String, AtomicLong> calls = new ConcurrentHashMap<>();
    private final Random random = new Random(42);
    private byte[] cover;

    public static void main(String[] args) throws Exception {
        int users = args.length > 0 ? Integer.parseInt(args[0]) : 1;
        System.setProperty("spring.devtools.restart.enabled", "false");
        int status = 1;
        try {
            new CapacityHarness().run(users);
            status = 0;
        } catch (Throwable e) {
            e.printStackTrace();
        } finally {
            System.exit(status);
        }
    }

    private void run(int userCount) throws Exception {
        cover = coverJpeg();
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 1024);
        stub.createContext("/", this::serve);
        ExecutorService stubThreads = Executors.newFixedThreadPool(64);
        ExecutorService clientThreads = Executors.newFixedThreadPool(CLIENT_CONCURRENCY);
        stub.setExecutor(stubThreads);
        stub.start();
        try {
            measure(userCount, "http://127.0.0.1:" + stub.getAddress().getPort(), clientThreads);
        } finally {
            stub.stop(0);
            stubThreads.shutdownNow();
            clientThreads.shutdownNow();
        }
    }

    private void measure(int userCount, String base, ExecutorService clientThreads) throws Exception {
        CountDownLatch warmedUp = watchStartupRefresh();

        List<String> users = new ArrayList<>();
        for (int i = 1; i <= userCount; i++) {
            users.add(String.format("user-%02d", i));
        }
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        try (ConfigurableApplicationContext app = SpringApplication.run(GithubStatsApiApplication.class,
                "--spring.config.name=capacity",
                "--spring.devtools.restart.enabled=false",
                "--server.port=" + port,
                "--github.token=stub", "--wakatime.api-key=stub", "--lastfm.api-key=stub",
                "--github.graphql-url=" + base + "/graphql",
                "--github.rest-url=" + base,
                "--wakatime.base-url=" + base + "/waka",
                // empty values override credentials inherited from the shell
                "--wakatime.oauth.access-token=", "--wakatime.oauth.client-id=",
                "--wakatime.oauth.client-secret=", "--wakatime.oauth.refresh-token=",
                "--wakatime.oauth.redirect-uri=",
                "--lastfm.base-url=" + base + "/lastfm/",
                "--music.source=" + System.getProperty("music.source", "listenbrainz"),
                "--listenbrainz.base-url=" + base + "/lb",
                "--listenbrainz.cover-base-url=" + base + "/caa",
                "--listenbrainz.user=" + OWNER,
                "--wakatime.key-owner=" + OWNER,
                "--stats.allowed-users=" + String.join(",", users),
                "--stats.owner=" + OWNER,
                "--stats.limits.max-users=" + (userCount + 1),
                "--stats.limits.user-requests-per-minute=" + System.getProperty("limit.user", "0"),
                "--stats.limits.ip-requests-per-minute=" + System.getProperty("limit.ip", "0"),
                "--stats.limits.owner-reserve=" + System.getProperty("limit.reserve", "0"))) {
            if (!warmedUp.await(STARTUP_TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException("the startup warm-up did not finish");
            }
            report(app, users, port, clientThreads);
        }
    }

    /** Opens when the application logs the last line of its refresh chain; each log event is one write. */
    static CountDownLatch watchStartupRefresh() {
        CountDownLatch finished = new CountDownLatch(1);
        System.setOut(new PrintStream(System.out, true) {
            @Override
            public void write(byte[] bytes, int offset, int length) {
                super.write(bytes, offset, length);
                if (new String(bytes, offset, length, StandardCharsets.UTF_8).contains("--- [Maintenance] Ciclo")) {
                    finished.countDown();
                }
            }
        });
        return finished;
    }

    private void report(ConfigurableApplicationContext app, List<String> users, int port,
            ExecutorService clientThreads) throws Exception {
        int userCount = users.size();
        long warmupCalls = total();
        Map<String, Long> warmupByEndpoint = snapshot();
        reset();
        long idleHeap = heapAfterGc();
        CacheManager caches = app.getBean(CacheManager.class);
        Map<String, Set<String>> ownerBefore = ownerKeys(caches);

        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .executor(clientThreads).build();
        List<URI> requests = new ArrayList<>();
        for (String user : users) {
            for (String path : cardSet(user)) {
                requests.add(URI.create("http://127.0.0.1:" + port + path));
            }
        }

        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long cpu0 = os.getProcessCpuTime();
        LoadResult cold = load(client, requests);
        long cpu1 = os.getProcessCpuTime();
        long coldCalls = total();
        Map<String, Long> coldByEndpoint = snapshot();
        reset();

        LoadResult warm = new LoadResult(List.of());
        for (int i = 0; i < WARM_ROUNDS; i++) {
            warm = warm.plus(load(client, requests));
        }
        long cpu2 = os.getProcessCpuTime();
        long warmCalls = total();

        long entries = 0;
        Map<String, Long> perCache = new TreeMap<>();
        for (String name : caches.getCacheNames()) {
            Cache<Object, Object> nativeCache = nativeCache(caches, name);
            nativeCache.cleanUp();
            long size = nativeCache.estimatedSize();
            entries += size;
            perCache.put(name, size);
        }
        Map<String, Set<String>> ownerLost = lostKeys(ownerBefore, ownerKeys(caches));
        long heap = heapAfterGc();
        long nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage().getUsed();
        long direct = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .mapToLong(BufferPoolMXBean::getMemoryUsed).sum();

        System.out.println();
        System.out.println("=== capacity users=" + userCount + " requests/pass=" + requests.size() + " ===");
        System.out.printf("heap idle MB=%.1f, heap after load MB=%.1f, non-heap MB=%.1f, direct MB=%.1f,"
                + " threads=%d, working set MB=%s%n",
                mb(idleHeap), mb(heap), mb(nonHeap), mb(direct),
                ManagementFactory.getThreadMXBean().getThreadCount(), workingSetMb());
        System.out.printf("cache entries=%d %s%n", entries, perCache);
        System.out.println("owner's cache entries lost: " + describeLoss(ownerBefore, ownerLost));
        System.out.println("responses cold " + cold.counts() + "; warm " + warm.counts());
        System.out.println("latency of complete cards cold " + cold.latency() + "; warm " + warm.latency());
        System.out.printf("cpu ms per request (any outcome) cold=%.1f warm=%.1f%n",
                (cpu1 - cpu0) / 1e6 / requests.size(), (cpu2 - cpu1) / 1e6 / (requests.size() * WARM_ROUNDS));
        System.out.println("upstream calls startup warm-up=" + warmupCalls + " " + warmupByEndpoint);
        System.out.println("upstream calls cold pass=" + coldCalls + " " + coldByEndpoint);
        System.out.println("upstream calls warm passes=" + warmCalls);
        cold.plus(warm).requireComplete(Boolean.getBoolean("incomplete.allowed"));
    }

    /** A typical profile README: stats, streak, languages, graph, contributions, music and three pins. */
    private static List<String> cardSet(String user) {
        return List.of(
                "/api/stats?username=" + user,
                "/api/streak?username=" + user,
                "/api/langs?username=" + user,
                "/api/graph?username=" + user,
                "/api/contrib?username=" + user,
                "/api/music?user=" + user,
                "/api/layout/pins?username=" + user + "&repo1=alpha&repo2=beta&repo3=gamma");
    }

    static LoadResult load(HttpClient client, List<URI> uris) {
        Semaphore inFlight = new Semaphore(CLIENT_CONCURRENCY);
        List<CompletableFuture<LoadResult.Response>> futures = new ArrayList<>();
        for (URI uri : uris) {
            inFlight.acquireUninterruptibly();
            long start = System.nanoTime();
            futures.add(client.sendAsync(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofString())
                    .handle((r, e) -> {
                        long millis = (System.nanoTime() - start) / 1_000_000;
                        inFlight.release();
                        LoadResult.Outcome outcome = e != null ? LoadResult.Outcome.FAILED
                                : LoadResult.outcome(uri.getPath(), r.statusCode(), r.body());
                        if (outcome != LoadResult.Outcome.COMPLETE) {
                            System.out.println("no complete card: " + outcome + " " + uri + " "
                                    + (e != null ? e : r.statusCode()));
                        }
                        return new LoadResult.Response(outcome, millis);
                    }));
        }
        return new LoadResult(futures.stream().map(CompletableFuture::join).toList());
    }

    // ---------------------------------------------------------------- stub

    private void serve(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String query = ex.getRequestURI().getRawQuery() == null ? "" : ex.getRequestURI().getRawQuery();
        String body;
        try (InputStream in = ex.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String endpoint;
        String json = null;
        byte[] bytes = null;
        int latency;
        if (path.equals("/graphql")) {
            if (body.contains("contributionDays")) {
                endpoint = "github graphql contributions";
                json = contributions();
                latency = 450;
            } else if (body.contains("languages(first: 10")) {
                endpoint = "github graphql languages";
                json = languages();
                latency = 900;
            } else if (body.contains("repository(owner")) {
                endpoint = "github graphql repository";
                json = "{\"data\":{\"repository\":{\"name\":\"alpha\",\"description\":\"Sample project\","
                        + "\"stargazerCount\":12,\"forkCount\":3,\"primaryLanguage\":{\"name\":\"Java\","
                        + "\"color\":\"#b07219\"},\"object\":{\"history\":{\"totalCount\":" + REPO_COMMITS + "}}}}}";
                latency = 300;
            } else {
                endpoint = "github graphql stats";
                json = stats();
                latency = 500;
            }
        } else if (path.startsWith("/search/commits")) {
            endpoint = "github rest search";
            json = "{\"total_count\":" + COMMITS + ",\"incomplete_results\":false,\"items\":[]}";
            latency = 400;
        } else if (path.startsWith("/waka/")) {
            if (path.endsWith("/summaries")) {
                endpoint = "wakatime summaries";
                json = summaries(query);
                latency = 450;
            } else if (path.endsWith("/all_time_since_today")) {
                endpoint = "wakatime all_time";
                json = "{\"data\":{\"text\":\"" + ALL_TIME + "\",\"total_seconds\":4442700.0,"
                        + "\"is_up_to_date\":true,\"percent_calculated\":100}}";
                latency = 300;
            } else {
                endpoint = "wakatime stats";
                json = weeklyStats();
                latency = 500;
            }
        } else if (path.startsWith("/lastfm/")) {
            String method = param(query, "method");
            endpoint = "lastfm " + method;
            String subject = param(query, "user") != null ? param(query, "user") : param(query, "artist");
            json = lastFm(method, subject, "http://" + ex.getRequestHeaders().getFirst("Host"));
            latency = 250;
        } else if (path.startsWith("/lb/")) {
            if (path.endsWith("/playing-now")) {
                endpoint = "listenbrainz playing-now";
                json = listens(1);
            } else {
                endpoint = "listenbrainz listens";
                String count = param(query, "count");
                json = listens(Math.min(LISTENS_PER_WINDOW, count == null ? 25 : Integer.parseInt(count)));
            }
            latency = 250;
        } else if (path.startsWith("/img/") || path.startsWith("/caa/")) {
            endpoint = "image download";
            bytes = cover;
            latency = 120;
        } else {
            endpoint = "unknown " + path;
            json = "{}";
            latency = 0;
        }
        calls.computeIfAbsent(endpoint, k -> new AtomicLong()).incrementAndGet();
        sleep(latency + random.nextInt(Math.max(1, latency / 5)));
        byte[] out = bytes != null ? bytes : json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", bytes != null ? "image/jpeg" : "application/json");
        ex.sendResponseHeaders(200, out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }

    private static String stats() {
        StringBuilder nodes = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            nodes.append(i == 0 ? "" : ",").append("{\"stargazers\":{\"totalCount\":").append(i % 7).append("}}");
        }
        return "{\"data\":{\"user\":{\"pullRequests\":{\"totalCount\":87},\"issues\":{\"totalCount\":23},"
                + "\"repositoriesContributedTo\":{\"totalCount\":14},\"followers\":{\"totalCount\":56},"
                + "\"contributionsCollection\":{\"contributionCalendar\":{\"totalContributions\":987}},"
                + "\"repositories\":{\"nodes\":[" + nodes + "]}}}}";
    }

    private static String contributions() {
        StringBuilder weeks = new StringBuilder();
        LocalDate day = LocalDate.now().minusDays(370);
        for (int w = 0; w < 53; w++) {
            weeks.append(w == 0 ? "" : ",").append("{\"contributionDays\":[");
            for (int d = 0; d < 7; d++) {
                weeks.append(d == 0 ? "" : ",").append("{\"date\":\"").append(day).append("\",\"contributionCount\":")
                        .append((w * 7 + d) % 9).append(",\"color\":\"#40c463\"}");
                day = day.plusDays(1);
            }
            weeks.append("]}");
        }
        return "{\"data\":{\"user\":{\"contributionsCollection\":{\"contributionCalendar\":{\"weeks\":["
                + weeks + "]}}}}}";
    }

    private static final String[] LANGS = { "Java", "TypeScript", "JavaScript", "Python", "CSS", "HTML", "Shell",
            "Go", "Rust", "C#", "Kotlin", "Dockerfile" };

    private static String languages() {
        StringBuilder repos = new StringBuilder();
        for (int r = 0; r < 100; r++) {
            repos.append(r == 0 ? "" : ",").append("{\"name\":\"repo-").append(r).append("\",\"languages\":{\"edges\":[");
            for (int l = 0; l < 5; l++) {
                repos.append(l == 0 ? "" : ",").append("{\"size\":").append(10_000 + r * 97 + l * 1_000)
                        .append(",\"node\":{\"name\":\"").append(LANGS[(r + l) % LANGS.length])
                        .append("\",\"color\":\"#3572A5\"}}");
            }
            repos.append("]}}");
        }
        return "{\"data\":{\"user\":{\"repositories\":{\"nodes\":[" + repos + "]}}}}";
    }

    private static String items(int count) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            sb.append(i == 0 ? "" : ",").append("{\"name\":\"").append(LANGS[i % LANGS.length])
                    .append("\",\"total_seconds\":").append(3600 - i * 100).append(",\"percent\":")
                    .append(20 - i).append(".5,\"digital\":\"1:00:00\",\"text\":\"1 hr ").append(i)
                    .append(" mins\",\"hours\":1,\"minutes\":").append(i).append(",\"seconds\":0}");
        }
        return sb.append("]").toString();
    }

    private static String summaries(String query) {
        LocalDate start = LocalDate.parse(param(query, "start"));
        LocalDate end = LocalDate.parse(param(query, "end"));
        StringBuilder days = new StringBuilder();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            days.append(days.isEmpty() ? "" : ",").append("{\"grand_total\":{\"total_seconds\":14400.0,"
                    + "\"text\":\"" + DAY_TIME + "\",\"digital\":\"4:00\",\"hours\":4,\"minutes\":0},\"range\":{\"date\":\"")
                    .append(d).append("\",\"start\":\"").append(d).append("T00:00:00Z\",\"end\":\"").append(d)
                    .append("T23:59:59Z\"},\"languages\":").append(items(10)).append(",\"editors\":")
                    .append(items(2)).append(",\"projects\":").append(items(6)).append(",\"categories\":")
                    .append(items(2)).append(",\"operating_systems\":").append(items(1)).append(",\"machines\":")
                    .append(items(1)).append(",\"dependencies\":").append(items(8)).append("}");
        }
        return "{\"data\":[" + days + "],\"cumulative_total\":{\"seconds\":0}}";
    }

    private static String weeklyStats() {
        return "{\"data\":{\"languages\":" + items(30) + ",\"editors\":" + items(3) + ",\"projects\":" + items(15)
                + ",\"operating_systems\":" + items(2) + ",\"categories\":" + items(2) + ",\"machines\":" + items(2)
                + ",\"human_readable_total\":\"28 hrs 10 mins\",\"total_seconds\":101400.0}}";
    }

    private static final int LISTENS_PER_WINDOW = 300;

    private static String listens(int count) {
        long now = System.currentTimeMillis() / 1000;
        StringBuilder sb = new StringBuilder("{\"payload\":{\"listens\":[");
        for (int i = 0; i < count; i++) {
            int album = i % 12;
            sb.append(i == 0 ? "" : ",").append("{\"listened_at\":").append(now - 60L - i * 200L)
                    .append(",\"track_metadata\":{\"artist_name\":\"Artist ").append(album % 8)
                    .append("\",\"track_name\":\"Track ").append(i % 40).append("\",\"release_name\":\"Album ")
                    .append(album).append("\",\"mbid_mapping\":{\"caa_id\":").append(1000 + album)
                    .append(",\"caa_release_mbid\":\"").append(new java.util.UUID(0, album)).append("\"}}}");
        }
        return sb.append("]}}").toString();
    }

    private static final String PLACEHOLDER = "https://lastfm.freetls.fastly.net/i/u/300x300/"
            + "2a96cbd8b46e442fc41c2b86b821562f.png";

    private static String images(String url) {
        return "[{\"#text\":\"" + url + "\",\"size\":\"small\"},{\"#text\":\"" + url + "\",\"size\":\"medium\"},"
                + "{\"#text\":\"" + url + "\",\"size\":\"large\"},{\"#text\":\"" + url + "\",\"size\":\"extralarge\"}]";
    }

    private static String lastFm(String method, String user, String origin) {
        String u = user == null ? "artist" : user;
        return switch (method) {
            case "user.getrecenttracks" -> "{\"recenttracks\":{\"track\":[{\"name\":\"Song for " + u
                    + "\",\"artist\":{\"#text\":\"Band " + u + "\",\"mbid\":\"\"},\"album\":{\"#text\":\"Record "
                    + u + "\",\"mbid\":\"\"},\"image\":" + images(origin + "/img/" + u + "-track.jpg")
                    + ",\"@attr\":{\"nowplaying\":\"true\"},\"url\":\"https://example.invalid/track\"}],"
                    + "\"@attr\":{\"user\":\"" + u + "\",\"totalPages\":\"9000\",\"total\":\"9000\"}}}";
            case "track.getInfo" -> "{\"track\":{\"name\":\"Song\",\"userplaycount\":\"42\",\"listeners\":\"1000\","
                    + "\"playcount\":\"50000\",\"toptags\":{\"tag\":[{\"name\":\"rock\"},{\"name\":\"indie\"}]},"
                    + "\"wiki\":{\"summary\":\"" + "x".repeat(1500) + "\"}}}";
            case "user.gettopartists" -> {
                StringBuilder sb = new StringBuilder("{\"topartists\":{\"artist\":[");
                for (int i = 0; i < 3; i++) {
                    sb.append(i == 0 ? "" : ",").append("{\"name\":\"Artist ").append(u).append('-').append(i)
                            .append("\",\"playcount\":\"").append(300 - i * 50).append("\",\"image\":")
                            .append(images(PLACEHOLDER)).append('}');
                }
                yield sb.append("]}}").toString();
            }
            case "user.gettopalbums" -> {
                StringBuilder sb = new StringBuilder("{\"topalbums\":{\"album\":[");
                for (int i = 0; i < 3; i++) {
                    sb.append(i == 0 ? "" : ",").append("{\"name\":\"Album ").append(u).append('-').append(i)
                            .append("\",\"playcount\":\"").append(120 - i * 20).append("\",\"artist\":{\"#text\":"
                                    + "\"Artist\",\"name\":\"Artist\"},\"image\":")
                            .append(images(origin + "/img/" + u + "-album-" + i + ".jpg")).append('}');
                }
                yield sb.append("]}}").toString();
            }
            default -> "{\"topalbums\":{\"album\":[{\"name\":\"Best of\",\"playcount\":\"999\",\"artist\":{\"#text\":"
                    + "\"Artist\"},\"image\":" + images(origin + "/img/artist-" + Math.abs(u.hashCode() % 100000)
                    + ".jpg") + "}]}}";
        };
    }

    // ---------------------------------------------------------------- helpers

    private static String param(String query, String name) {
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private byte[] coverJpeg() throws IOException {
        BufferedImage image = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 300; y++) {
            for (int x = 0; x < 300; x++) {
                int noise = random.nextInt(40);
                image.setRGB(x, y, ((x * 255 / 300 + noise) % 256) << 16 | ((y * 255 / 300) % 256) << 8 | noise * 3);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return out.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static Cache<Object, Object> nativeCache(CacheManager manager, String name) {
        return (Cache<Object, Object>) manager.getCache(name).getNativeCache();
    }

    /** The owner's keys in each cache that holds any. */
    static Map<String, Set<String>> ownerKeys(CacheManager caches) {
        Map<String, Set<String>> keys = new TreeMap<>();
        for (String name : caches.getCacheNames()) {
            Cache<Object, Object> nativeCache = nativeCache(caches, name);
            nativeCache.cleanUp();
            Set<String> owned = nativeCache.asMap().keySet().stream().map(Object::toString)
                    .filter(key -> key.contains(OWNER)).collect(Collectors.toCollection(TreeSet::new));
            if (!owned.isEmpty()) {
                keys.put(name, owned);
            }
        }
        return keys;
    }

    /** The keys of each cache that were there before and are gone, without the caches that kept all. */
    static Map<String, Set<String>> lostKeys(Map<String, Set<String>> before, Map<String, Set<String>> after) {
        Map<String, Set<String>> lost = new TreeMap<>();
        before.forEach((name, keys) -> {
            Set<String> gone = new TreeSet<>(keys);
            gone.removeAll(after.getOrDefault(name, Set.of()));
            if (!gone.isEmpty()) {
                lost.put(name, gone);
            }
        });
        return lost;
    }

    /** How many of its owner keys each cache lost, such as {@code {wakatime_summary=1 of 2}}. */
    private static Map<String, String> describeLoss(Map<String, Set<String>> before, Map<String, Set<String>> lost) {
        Map<String, String> text = new TreeMap<>();
        lost.forEach((name, keys) -> text.put(name, keys.size() + " of " + before.get(name).size()));
        return text;
    }

    private long total() {
        return calls.values().stream().mapToLong(AtomicLong::get).sum();
    }

    private Map<String, Long> snapshot() {
        Map<String, Long> map = new TreeMap<>();
        calls.forEach((k, v) -> map.put(k, v.get()));
        return map;
    }

    private void reset() {
        calls.clear();
    }

    private static long heapAfterGc() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(200);
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    private static String workingSetMb() {
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command",
                    "(Get-Process -Id " + ProcessHandle.current().pid() + ").WorkingSet64").start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return String.format("%.1f", Long.parseLong(out) / 1048576.0);
        } catch (Exception e) {
            return "n/a";
        }
    }

    private static double mb(long bytes) {
        return bytes / 1048576.0;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
