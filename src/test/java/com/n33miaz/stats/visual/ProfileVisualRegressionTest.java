package com.n33miaz.stats.visual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.CacheMaintenanceService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.LastFmService;
import com.n33miaz.stats.service.ListenBrainzService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Renders every card URL used on the owner's GitHub profile through the running service, with fixed data, a fixed
 * clock and recorded icon downloads, and compares each response byte for byte with the approved snapshot in
 * {@code src/test/resources/visual/profile}. Each URL is also compared with the approved {@code urls.txt}, because the
 * fixed data ignores some parameters. Any change in what the profile shows fails here; on failure the expected
 * and actual SVGs and a side-by-side page are written to {@code target/visual-diff} for the CI artifact.
 * Run with {@code -Dvisual.update=true} to rewrite the snapshots (the change then needs the owner's approval).
 * The CI gate in {@code .github/scripts/compare-profile-cards.sh} reads the markers written to {@code target/visual-gate}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logging.file.name=",
        "github.token=visual-test",
        "wakatime.api-key=",
        "lastfm.api-key=",
        "music.source=listenbrainz",
        "listenbrainz.user=n33miaz",
        "stats.allowed-users=n33miaz",
        "app.timezone=America/Sao_Paulo"
})
@Import(ProfileVisualRegressionTest.FixedEnvironment.class)
class ProfileVisualRegressionTest {

    static final String RESOURCE_DIR = "/visual/profile/";
    static final Path SOURCE_DIR = Paths.get("src", "test", "resources", "visual", "profile");
    static final Path DIFF_DIR = Paths.get("target", "visual-diff");
    static final Instant NOW = Instant.parse("2026-12-03T18:00:00Z");
    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    static final int EXPECTED_URL_COUNT = 16;
    static final String DEFAULT_BACKGROUND = "#0d1117";
    private static final String SVG_NAMESPACE = "http://www.w3.org/2000/svg";
    private static final Set<String> SMIL_ELEMENTS =
            Set.of("animate", "animateColor", "animateMotion", "animateTransform", "discard", "set");
    static final Pattern SNAPSHOT_NAME = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9])?");
    /** Markers the CI gate reads: one file per compared card, one per confirmed change, one for the inventory check. */
    static final Path GATE_DIR = Paths.get("target", "visual-gate");

    private static final Set<String> UNRECORDED_URLS = ConcurrentHashMap.newKeySet();

    private static final Locale HOST_LOCALE = Locale.getDefault();
    private static final TimeZone HOST_TIME_ZONE = TimeZone.getDefault();

    static {
        pinLocale();
    }

    /** The service runs with an English locale and UTC; number and date formatting must not follow the build host. */
    @BeforeAll
    static void pinLocale() {
        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @LocalServerPort
    int port;

    @MockitoBean
    GithubService githubService;
    @MockitoBean
    WakaTimeService wakaTimeService;
    @MockitoSpyBean
    ListenBrainzService listenBrainzService;
    @MockitoBean
    CacheMaintenanceService cacheMaintenanceService;

    record ProfileUrl(String name, String path, String background) {
        @Override
        public String toString() {
            return name;
        }
    }

    static List<ProfileUrl> profileUrls() {
        return parseProfileUrls(resource(RESOURCE_DIR + "urls.txt"));
    }

    static List<ProfileUrl> parseProfileUrls(String text) {
        List<ProfileUrl> urls = new ArrayList<>();
        for (String line : text.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+", 3);
            if (parts.length < 2) {
                throw new IllegalArgumentException("urls.txt line without a path: " + trimmed);
            }
            String name = snapshotName(parts[0]);
            String path = parts[1];
            requestUri(0, path);
            String background = parts.length == 3 ? parts[2] : DEFAULT_BACKGROUND;
            if (!background.matches("#[0-9a-fA-F]{6}")) {
                throw new IllegalArgumentException("invalid profile background: " + background);
            }
            urls.add(new ProfileUrl(name, path, background.toLowerCase(Locale.ROOT)));
        }
        return urls;
    }

    /** A snapshot name becomes one file name in the snapshot and diff directories, so it is a single safe component. */
    static String snapshotName(String name) {
        if (!SNAPSHOT_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("snapshot name must match " + SNAPSHOT_NAME.pattern() + ": " + name);
        }
        return name;
    }

    @BeforeEach
    void fixedData() {
        @SuppressWarnings("unchecked")
        Map<String, String> iconCache = (Map<String, String>) ReflectionTestUtils.getField(BadgeService.class,
                "ETERNAL_ICON_CACHE");
        iconCache.clear();

        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(
                new GithubService.StatsData(6139, 7412, 13, 1502, 480, new GithubService.Rank("B+", 38.5))));
        StreakStatsDto streak = new StreakStatsDto(6873, 18, "Nov 16 - Dec 03", 30, "Oct 18 - Nov 16");
        when(githubService.fetchStreakStats(anyString())).thenReturn(Mono.just(streak));
        when(githubService.fetchStreakStats(anyString(), any())).thenReturn(Mono.just(streak));
        when(githubService.fetchTopLanguages(anyString())).thenReturn(Mono.just(List.of(
                new GithubService.LanguageStat("TypeScript", "#3178c6", 403_000, 40.3),
                new GithubService.LanguageStat("C#", "#178600", 155_000, 15.5),
                new GithubService.LanguageStat("Java", "#b07219", 154_000, 15.4),
                new GithubService.LanguageStat("Python", "#3572A5", 148_000, 14.8),
                new GithubService.LanguageStat("Rust", "#dea584", 118_000, 11.8),
                new GithubService.LanguageStat("Dart", "#00B4AB", 23_000, 2.3))));
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.just(contributions()));
        when(githubService.fetchRepository(eq("n33miaz"), anyString())).thenAnswer(
                inv -> Mono.fromCallable(() -> repository(inv.getArgument(1))));

        Instant fetched = NOW.minusSeconds(600);
        when(wakaTimeService.getWeeklyStats(anyString())).thenReturn(Mono.just(new WakaTimeService.Timed<>(
                new WakaTimeStatsResponse(new WakaTimeStatsResponse.Data(List.of(
                        new WakaTimeStatsResponse.Item("TypeScript", 38.4, "9 hrs 12 mins"),
                        new WakaTimeStatsResponse.Item("Java", 25.3, "6 hrs 4 mins"),
                        new WakaTimeStatsResponse.Item("Python", 13.9, "3 hrs 20 mins"),
                        new WakaTimeStatsResponse.Item("Rust", 9.0, "2 hrs 10 mins"),
                        new WakaTimeStatsResponse.Item("PowerShell", 7.6, "1 hr 49 mins"),
                        new WakaTimeStatsResponse.Item("Markdown", 5.8, "1 hr 23 mins")),
                        List.of(), "23 hrs 58 mins")),
                fetched)));
        when(wakaTimeService.getAllTimeStats(anyString())).thenReturn(Mono.just(new WakaTimeService.Timed<>(
                new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("1,204 hrs 33 mins", 4_336_380)),
                fetched)));
        when(wakaTimeService.getDailySummaries(anyString(), anyInt())).thenReturn(Mono.just(new WakaTimeService.Timed<>(
                dailySummaries(), fetched)));
        when(wakaTimeService.getDailySummaries(anyString(), anyInt(), any())).thenReturn(Mono.just(new WakaTimeService.Timed<>(
                dailySummaries(), fetched)));
        when(wakaTimeService.dataAgeNotice(any())).thenReturn(null);

        doReturn(Mono.just(
                new LastFmService.MusicDashboardData(
                        new LastFmService.TrackInfo("Midnight City", "M83", "Hurry Up, We're Dreaming",
                                cover("#3b1f5c"), true, "Now playing", 42),
                        List.of(new LastFmService.SimpleItem("M83", "128 plays", cover("#1f3b5c"), "128"),
                                new LastFmService.SimpleItem("Daft Punk", "97 plays", cover("#5c1f2e"), "97"),
                                new LastFmService.SimpleItem("Tame Impala", "64 plays", cover("#1f5c3b"), "64")),
                        List.of(new LastFmService.SimpleItem("Random Access Memories", "Daft Punk", cover("#5c4a1f"), "41"),
                                new LastFmService.SimpleItem("Currents", "Tame Impala", cover("#2e1f5c"), "33"),
                                new LastFmService.SimpleItem("Saturdays = Youth", "M83", cover("#1f4f5c"), "21"))))).when(listenBrainzService).getDashboardData(anyString(), anyString());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("profileUrls")
    void profileCardMatchesApprovedSnapshot(ProfileUrl url) throws Exception {
        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(requestUri(port, url.path())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        String actual = normalize(new String(response.body(), StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), url.name() + " answered " + response.statusCode() + ": " + actual);
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("image/svg+xml"),
                url.name() + " is not served as SVG");

        Path snapshot = SOURCE_DIR.resolve(url.name() + ".svg");
        if (Boolean.getBoolean("visual.update")) {
            Files.createDirectories(SOURCE_DIR);
            Files.writeString(snapshot, actual, StandardCharsets.UTF_8);
            return;
        }
        String approved = approvedSnapshot(url.name());
        String change = cardChange(url, approved, actual);
        if (change != null) {
            writeDiff(DIFF_DIR, url.name(), approved, actual,
                    approvedBackground(url.name(), url.background()), url.background());
            divergence(url.name(), change);
        }
        mark("compared", url.name());
    }

    /** What differs from the approved card, or null when its URL, image and background are the approved ones. */
    static String cardChange(ProfileUrl url, String approved, String actual) throws IOException {
        if (approved == null) {
            return url.name() + ": no approved snapshot. Render it with -Dvisual.update=true; "
                    + "the owner approves the new image.";
        }
        String approvedPath = approvedUrl(url.name()).map(ProfileUrl::path).orElse("(not listed)");
        if (!approvedPath.equals(url.path())) {
            return url.name() + ": the card URL changed from " + approvedPath + " to " + url.path()
                    + ". A new URL needs the owner's approval, even when the image is the same.";
        }
        if (!approved.equals(actual) || !approvedBackground(url.name(), url.background()).equals(url.background())) {
            return url.name() + ": the card the profile shows changed. Before/after images: "
                    + "target/visual-diff/" + url.name() + ".html. A visible change needs the owner's approval.";
        }
        return null;
    }

    @Test
    void unknownRepositoryIsNotRendered() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(requestUri(port, "/api/pin?username=n33miaz&repo=example-ap1")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(400, response.statusCode(), response.body());
    }

    /**
     * Records a change the comparator confirmed. It fails the test unless {@code -Dvisual.approved=true}, which the CI
     * sets only for an approved head commit; any other failure (status, content type, startup, baseline) still fails.
     */
    static void divergence(String name, String message) throws IOException {
        divergence(List.of(name), message);
    }

    static void divergence(List<String> names, String message) throws IOException {
        for (String name : names) {
            mark("diverged", name);
        }
        if (!names.isEmpty() && !Boolean.getBoolean("visual.approved")) {
            fail(message);
        }
    }

    static void mark(String kind, String name) throws IOException {
        Path dir = GATE_DIR.resolve(kind);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(snapshotName(name)), "", StandardCharsets.UTF_8);
    }

    @Test
    void urlListAndSnapshotsMatch() throws IOException {
        List<ProfileUrl> urls = profileUrls();
        assertEquals(EXPECTED_URL_COUNT, urls.size(), "the profile uses " + EXPECTED_URL_COUNT + " card URLs");
        Set<String> names = urls.stream().map(ProfileUrl::name).collect(Collectors.toCollection(TreeSet::new));
        assertEquals(urls.size(), names.size(), "duplicate snapshot names in urls.txt");
        if (Boolean.getBoolean("visual.update")) {
            return;
        }
        assertEquals(names, svgNames(SOURCE_DIR), "every profile URL has exactly one approved snapshot");
        Path baseline = baselineDir();
        List<String> removed = baseline == null ? List.of()
                : svgNames(baseline).stream().filter(n -> !names.contains(n)).toList();
        for (String name : removed) {
            String background = approvedBackground(name, DEFAULT_BACKGROUND);
            writeDiff(DIFF_DIR, name, Files.readString(baseline.resolve(name + ".svg")), null,
                    background, background);
        }
        Files.createDirectories(GATE_DIR);
        Files.writeString(GATE_DIR.resolve("inventory"), "", StandardCharsets.UTF_8);
        divergence(removed, removed + ": the base branch shows these cards and this change removes them.");
    }

    static Set<String> svgNames(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(f -> f.endsWith(".svg"))
                    .map(f -> f.substring(0, f.length() - 4))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    @AfterAll
    static void restoreHostLocale() {
        Locale.setDefault(HOST_LOCALE);
        TimeZone.setDefault(HOST_TIME_ZONE);
    }

    @AfterAll
    static void everyIconDownloadWasRecorded() {
        assertTrue(UNRECORDED_URLS.isEmpty(), "icon downloads without a recorded fixture (record them in "
                + "visual/icons/manifest.json): " + UNRECORDED_URLS);
    }

    /** Finish CSS animations and use the SVG's base values for SMIL animations. */
    static String still(String svg) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            Document document = builder.parse(new InputSource(new StringReader(svg)));
            Element root = document.getDocumentElement();
            if (!SVG_NAMESPACE.equals(root.getNamespaceURI()) || !"svg".equals(root.getLocalName())) {
                return "";
            }
            NodeList elements = document.getElementsByTagNameNS(SVG_NAMESPACE, "*");
            for (int i = elements.getLength() - 1; i >= 0; i--) {
                var element = elements.item(i);
                if (SMIL_ELEMENTS.contains(element.getLocalName())) {
                    element.getParentNode().removeChild(element);
                }
            }
            Element style = document.createElementNS(SVG_NAMESPACE, "style");
            style.setTextContent("*{animation-delay:0s!important;animation-duration:0s!important;transition:none!important}");
            root.insertBefore(style, root.getFirstChild());
            StringWriter output = new StringWriter();
            TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document), new StreamResult(output));
            return output.toString();
        } catch (SAXException e) {
            // Keep the raw file for diagnosis. The preview will report the failed decode.
            return "";
        } catch (IOException | ParserConfigurationException | TransformerException e) {
            throw new IllegalStateException("could not create the still SVG", e);
        }
    }

    static String normalize(String svg) {
        return svg.replace("\r\n", "\n");
    }

    /**
     * The approved snapshot: the committed one, or with {@code -Dvisual.baseline=<dir>} the one in that directory
     * (CI points it at the base branch snapshots, so a pull request that rewrites the snapshots still shows its diff).
     */
    static String approvedSnapshot(String name) throws IOException {
        snapshotName(name);
        Path baseline = baselineDir();
        if (baseline == null) {
            return resourceOrNull(RESOURCE_DIR + name + ".svg");
        }
        Path file = baseline.resolve(name + ".svg");
        return Files.exists(file) ? normalize(Files.readString(file, StandardCharsets.UTF_8)) : null;
    }

    /**
     * The {@code -Dvisual.baseline} directory, or null without it. A directory that is missing or holds no snapshot is
     * a broken extraction, not a set of new cards, so it fails instead of turning every card into an approvable change.
     */
    static Path baselineDir() throws IOException {
        String baseline = System.getProperty("visual.baseline");
        if (baseline == null || baseline.isBlank()) {
            return null;
        }
        Path dir = Paths.get(baseline);
        if (!Files.isDirectory(dir) || svgNames(dir).isEmpty()) {
            throw new IllegalStateException("visual.baseline has no snapshots: " + dir.toAbsolutePath());
        }
        return dir;
    }

    /** The card URL on the local server; a path that would reach another host or port is refused. */
    static URI requestUri(int port, String path) {
        if (!path.startsWith("/") || path.startsWith("//") || path.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("card path must be an absolute path on this server: " + path);
        }
        String origin = "localhost:" + port;
        URI uri = URI.create("http://" + origin + path);
        if (!"http".equals(uri.getScheme()) || !"localhost".equals(uri.getHost()) || uri.getPort() != port
                || uri.getRawUserInfo() != null || !origin.equals(uri.getRawAuthority())) {
            throw new IllegalArgumentException("card path leaves " + origin + ": " + path);
        }
        return uri;
    }

    static String approvedBackground(String name, String fallback) throws IOException {
        return approvedUrl(name).map(ProfileUrl::background).orElse(fallback);
    }

    /** The card's line in the approved inventory: the urls.txt next to the snapshots it is compared with. */
    static Optional<ProfileUrl> approvedUrl(String name) throws IOException {
        Path baseline = baselineDir();
        Path urls = (baseline == null ? SOURCE_DIR : baseline).resolve("urls.txt");
        return Files.exists(urls) ? parseProfileUrls(Files.readString(urls)).stream()
                .filter(url -> url.name().equals(name)).findFirst() : Optional.empty();
    }

    static void writeDiff(Path dir, String name, String expected, String actual,
                          String beforeBackground, String afterBackground) throws IOException {
        snapshotName(name);
        Files.createDirectories(dir);
        String before = writeDiffSide(dir, name + ".expected", expected);
        String after = writeDiffSide(dir, name + ".actual", actual);
        String page = resource("/visual/diff-template.html").replace("__NAME__", name)
                .replace("__BEFORE_IMAGE__", before).replace("__AFTER_IMAGE__", after)
                .replace("__BEFORE_BACKGROUND__", beforeBackground).replace("__AFTER_BACKGROUND__", afterBackground);
        Files.writeString(dir.resolve(name + ".html"), page, StandardCharsets.UTF_8);
    }

    private static String writeDiffSide(Path dir, String name, String svg) throws IOException {
        if (svg == null) {
            return "hidden";
        }
        Files.writeString(dir.resolve(name + ".svg"), svg, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve(name + ".still.svg"), still(svg), StandardCharsets.UTF_8);
        return "src=\"" + name + ".still.svg\"";
    }

    static String resource(String path) {
        String text = resourceOrNull(path);
        if (text == null) {
            throw new IllegalStateException("missing test resource " + path);
        }
        return text;
    }

    static String resourceOrNull(String path) {
        try (InputStream in = ProfileVisualRegressionTest.class.getResourceAsStream(path)) {
            return in == null ? null : normalize(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String cover(String color) {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 64 64\"><rect width=\"64\" height=\"64\" fill=\""
                + color + "\"/><circle cx=\"32\" cy=\"32\" r=\"14\" fill=\"#c9d1d9\" fill-opacity=\"0.35\"/></svg>";
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
    }

    static GithubResponse.Repository repository(String name) {
        return switch (name) {
            case "example-web" -> new GithubResponse.Repository(name, "Sample management website", 0, 0,
                    new GithubResponse.PrimaryLanguage("TypeScript", "#3178c6"),
                    new GithubResponse.ObjectData(new GithubResponse.History(367)));
            case "example-app" -> new GithubResponse.Repository(name, "Sample management mobile app", 0, 0,
                    new GithubResponse.PrimaryLanguage("Dart", "#00B4AB"),
                    new GithubResponse.ObjectData(new GithubResponse.History(167)));
            case "example-api" -> new GithubResponse.Repository(name, "Sample management REST API", 0, 0,
                    new GithubResponse.PrimaryLanguage("Java", "#b07219"),
                    new GithubResponse.ObjectData(new GithubResponse.History(456)));
            default -> throw new IllegalArgumentException("no fixture for repository " + name);
        };
    }

    static GithubContributionResponse contributions() {
        LocalDate end = LocalDate.ofInstant(NOW, ZONE);
        LocalDate start = end.minusDays(13 * 7 - 1);
        List<GithubContributionResponse.Week> weeks = new ArrayList<>();
        List<GithubContributionResponse.ContributionDay> days = new ArrayList<>();
        int i = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1), i++) {
            int count = (i * 7 + 3) % 11;
            days.add(new GithubContributionResponse.ContributionDay(d.toString(), count, count == 0 ? "#161b22" : "#39d353"));
            if (days.size() == 7) {
                weeks.add(new GithubContributionResponse.Week(List.copyOf(days)));
                days.clear();
            }
        }
        if (!days.isEmpty()) {
            weeks.add(new GithubContributionResponse.Week(List.copyOf(days)));
        }
        return new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(weeks)))));
    }

    static WakaTimeSummaryResponse dailySummaries() {
        LocalDate end = LocalDate.ofInstant(NOW, ZONE);
        double[] hours = { 2.5, 4.0, 1.25, 5.5, 3.0, 0.75, 3.2 };
        List<WakaTimeSummaryResponse.Summary> list = new ArrayList<>();
        for (int i = 0; i < hours.length; i++) {
            double seconds = hours[i] * 3600;
            int h = (int) hours[i];
            int m = (int) Math.round((hours[i] - h) * 60);
            list.add(new WakaTimeSummaryResponse.Summary(
                    new WakaTimeSummaryResponse.GrandTotal(seconds, h + " hrs " + m + " mins"),
                    new WakaTimeSummaryResponse.Range(end.minusDays(hours.length - 1 - i).toString())));
        }
        return new WakaTimeSummaryResponse(list);
    }

    @TestConfiguration
    static class FixedEnvironment {

        @Bean
        @Primary
        Clock visualFixedClock() {
            return Clock.fixed(NOW, ZONE);
        }

        @Bean
        @Primary
        WebClient.Builder visualRecordedIcons() {
            return WebClient.builder().exchangeFunction(recordedIcons());
        }

        static ExchangeFunction recordedIcons() {
            JsonNode manifest;
            try {
                manifest = new ObjectMapper().readTree(resource("/visual/icons/manifest.json"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return request -> {
                String url = request.url().toString();
                JsonNode entry = manifest.get(url);
                if (entry == null) {
                    UNRECORDED_URLS.add(url);
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                }
                int status = entry.get("status").asInt();
                if (status != 200) {
                    return Mono.just(ClientResponse.create(HttpStatus.valueOf(status)).build());
                }
                byte[] body = entry.has("oversize")
                        ? new byte[entry.get("oversize").asInt()]
                        : iconBytes(entry.get("file").asText());
                return Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header("Content-Type", "image/svg+xml")
                        .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(body)))
                        .build());
            };
        }

        static byte[] iconBytes(String file) {
            try (InputStream in = ProfileVisualRegressionTest.class.getResourceAsStream("/visual/icons/" + file)) {
                if (in == null) {
                    throw new IllegalStateException("missing icon fixture " + file);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
