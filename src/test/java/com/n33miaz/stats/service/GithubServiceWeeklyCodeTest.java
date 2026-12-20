package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Data;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Item;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import com.n33miaz.stats.limit.UsageLimitProperties;
import com.n33miaz.stats.service.WeeklyFocus.Mode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

class GithubServiceWeeklyCodeTest {

    private static final String PATCH = "@@ -1,2 +1,2 @@\\n context\\n-old\\n+new line\\n+more";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    private static Mono<ClientResponse> json(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json").body(body).build());
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void bindRequest(boolean guest) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/langs");
        request.addParameter("username", "demo");
        if (guest) {
            request.addParameter("waka_user", "guest-demo");
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void unsubscribedRejectedGuestDoesNotBlockOwnerFetch() {
        Clock clock = CLOCK;
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, clock);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, clock);
        GithubService service = guardedService(budget, guard, clock, Mono.defer(() -> json("[{\"name\":\"engine\"}]")));
        budget.record(UpstreamBudget.Provider.GITHUB);

        bindRequest(true);
        Mono<Map<String, Long>> rejected = service.fetchWeeklyCodeBytes("demo");

        bindRequest(false);
        assertEquals(Map.of("Rust", 15L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(Map.of(), rejected.block(Duration.ofSeconds(5)));
    }

    @Test
    void ownerDoesNotJoinGuestFetchAfterReserveIsReached() throws Exception {
        Clock clock = CLOCK;
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, clock);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, clock);
        Sinks.One<ClientResponse> pendingGuest = Sinks.one();
        AtomicInteger repositoryCalls = new AtomicInteger();
        Mono<ClientResponse> repositories = Mono.defer(() -> repositoryCalls.getAndIncrement() == 0
                ? pendingGuest.asMono() : json("[{\"name\":\"engine\"}]"));
        GithubService service = guardedService(budget, guard, clock, repositories);

        bindRequest(true);
        var guest = service.fetchWeeklyCodeBytes("demo").toFuture();
        assertTrue(budget.reservedForOwner(UpstreamBudget.Provider.GITHUB));

        bindRequest(false);
        var owner = service.fetchWeeklyCodeBytes("demo").toFuture();
        pendingGuest.tryEmitValue(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json").body("[{\"name\":\"engine\"}]").build());

        assertEquals(Map.of("Rust", 15L), owner.get(5, TimeUnit.SECONDS));
        assertEquals(Map.of(), guest.get(5, TimeUnit.SECONDS));
        assertEquals(2, repositoryCalls.get());
        assertEquals(Map.of("Rust", 15L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
    }

    @Test
    void cancelledGuestFetchKeepsGuestBudgetForLaterCalls() throws Exception {
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, CLOCK);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, CLOCK);
        Sinks.One<ClientResponse> pendingRepos = Sinks.one();
        GithubService service = guardedService(budget, guard, CLOCK, pendingRepos.asMono());

        bindRequest(true);
        var subscription = service.fetchWeeklyCodeBytes("demo").subscribe();
        assertEquals(1, budget.used(UpstreamBudget.Provider.GITHUB));
        assertTrue(budget.reservedForOwner(UpstreamBudget.Provider.GITHUB));

        subscription.dispose();
        pendingRepos.tryEmitValue(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json").body("[{\"name\":\"engine\"}]").build());

        assertEquals(1, budget.used(UpstreamBudget.Provider.GITHUB),
                "calls of a cancelled guest fetch must stay guest calls and respect the owner reserve");
    }

    @Test
    void cancelledGuestFetchDoesNotTagConcurrentOwnerCalls() throws Exception {
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, CLOCK);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, CLOCK);
        Sinks.One<ClientResponse> pendingGuest = Sinks.one();
        AtomicInteger repositoryCalls = new AtomicInteger();
        Mono<ClientResponse> repositories = Mono.defer(() -> repositoryCalls.getAndIncrement() == 0
                ? pendingGuest.asMono() : json("[{\"name\":\"engine\"}]"));
        GithubService service = guardedService(budget, guard, CLOCK, repositories);

        bindRequest(true);
        var guest = service.fetchWeeklyCodeBytes("demo").subscribe();
        guest.dispose();

        bindRequest(false);
        assertEquals(Map.of("Rust", 15L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(4, budget.used(UpstreamBudget.Provider.GITHUB));
    }

    private static GithubService guardedService(UpstreamBudget budget, UsageGuard guard, Clock clock,
            Mono<ClientResponse> repositories) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            if (path.equals("/users/demo/repos")) {
                return repositories;
            }
            if (path.equals("/repos/demo/engine/commits")) {
                return json("[{\"sha\":\"abc\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"}]}");
        });
        GithubService service = new GithubService(builder, "test-token", GithubService.DEFAULT_REST_URL, clock, budget, guard);
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE, CacheConfig.GITHUB_WEEKLY_CODE_FAILURE));
        return service;
    }

    private static GithubService service(List<String> paths, boolean failCommits) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            paths.add(path);
            if (path.equals("/users/demo/repos")) {
                return json("""
                        [{"name":"engine","fork":false},{"name":"copy","fork":true}]""");
            }
            if (failCommits) {
                return Mono.just(ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR).build());
            }
            if (path.equals("/repos/demo/engine/commits")) {
                return json("[{\"sha\":\"abc\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"},"
                    + "{\"filename\":\"logo.png\"},{\"filename\":\"notes.xyz\",\"patch\":\"+x\"}]}");
        });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE, CacheConfig.GITHUB_WEEKLY_CODE_FAILURE));
        return service;
    }

    @Test
    void sumsChangedBytesPerLanguageFromRecentCommits() {
        List<String> paths = new ArrayList<>();
        Map<String, Long> bytes = service(paths, false).fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        // "old" + "new line" + "more" = 3 + 8 + 4; context lines, binaries and unknown types are skipped.
        assertEquals(Map.of("Rust", 15L), bytes);
        assertTrue(paths.stream().noneMatch(p -> p.contains("/copy/")), "forks are not read");
    }

    @Test
    void secondCallIsServedFromCache() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, false);
        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        int calls = paths.size();

        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertEquals(calls, paths.size());
    }

    @Test
    void upstreamFailureYieldsEmptyMapAndIsCached() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, true);

        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        int before = paths.size();
        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("DEMO").block(Duration.ofSeconds(5)));
        assertEquals(before, paths.size(), "a failed fetch must be cached");
    }

    @Test
    void timeoutYieldsEmptyMapAndIsCached() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> Mono.never());

        StepVerifier.withVirtualTime(() -> service.fetchWeeklyCodeBytes("demo"))
                .thenAwait(Duration.ofSeconds(25))
                .expectNext(Map.of())
                .verifyComplete();
        int before = paths.size();
        StepVerifier.withVirtualTime(() -> service.fetchWeeklyCodeBytes("DEMO"))
                .thenAwait(Duration.ofSeconds(25))
                .expectNext(Map.of())
                .verifyComplete();
        assertEquals(1, before);
        assertEquals(before, paths.size(), "a timed-out fetch must be cached");
    }

    @Test
    void failureCacheExpiresAndAllowsRetry() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path ->
                Mono.just(ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR).build()));
        SimpleCacheManager manager = (SimpleCacheManager) new CacheConfig().cacheManager();
        manager.initializeCaches();
        ReflectionTestUtils.setField(service, "cacheManager", manager);
        CaffeineCache failure = (CaffeineCache) manager.getCache(CacheConfig.GITHUB_WEEKLY_CODE_FAILURE);
        var expiry = failure.getNativeCache().policy().expireAfterWrite().orElseThrow();
        assertEquals(Duration.ofMinutes(10), expiry.getExpiresAfter());

        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(1, paths.size());

        expiry.setExpiresAfter(Duration.ZERO);
        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(2, paths.size());
    }

    @Test
    void negativeFailureCacheMinutesAreClamped() {
        CacheConfig config = new CacheConfig();
        ReflectionTestUtils.setField(config, "weeklyCodeFailureMinutes", -1L);
        SimpleCacheManager manager = (SimpleCacheManager) config.cacheManager();
        manager.initializeCaches();
        CaffeineCache failure = (CaffeineCache) manager.getCache(CacheConfig.GITHUB_WEEKLY_CODE_FAILURE);
        assertEquals(Duration.ZERO,
                failure.getNativeCache().policy().expireAfterWrite().orElseThrow().getExpiresAfter());
    }

    @Test
    void guestBudgetRefusalDoesNotCacheFailureForOwner() {
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, CLOCK);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, CLOCK);
        GithubService service = guardedService(budget, guard, CLOCK, json("[{\"name\":\"engine\"}]"));

        bindRequest(true);
        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(1, budget.used(UpstreamBudget.Provider.GITHUB));
        bindRequest(false);
        assertEquals(Map.of("Rust", 15L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(4, budget.used(UpstreamBudget.Provider.GITHUB));
    }

    @Test
    void weeklyFetchCapsUpstreamCallsAndCachesSample() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) {
                return json("[{\"name\":\"one\"},{\"name\":\"two\"},{\"name\":\"three\"},"
                        + "{\"name\":\"four\"},{\"name\":\"five\"}]");
            }
            if (path.endsWith("/commits")) {
                return json("[{\"sha\":\"a\"},{\"sha\":\"b\"},{\"sha\":\"c\"},{\"sha\":\"d\"},"
                        + "{\"sha\":\"e\"},{\"sha\":\"f\"},{\"sha\":\"g\"},{\"sha\":\"h\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"}]}");
        });
        UsageLimitProperties limits = UsageLimitProperties.defaults();
        ReflectionTestUtils.setField(service, "guard", new UsageGuard(new AllowedUsers("demo", "", 10),
                new UpstreamBudget(limits, CLOCK), limits, CLOCK));
        bindRequest(false);

        Map<String, Long> sample = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        assertEquals(12, paths.size());
        assertEquals(Map.of("Rust", 135L), sample);
        assertEquals(sample, service.fetchWeeklyCodeBytes("DEMO").block(Duration.ofSeconds(5)));
        assertEquals(12, paths.size());
    }

    @Test
    void codeModeExcludesLockfilesFromLanguageTotals() {
        GithubService service = customService(new ArrayList<>(), path -> {
            if (path.equals("/users/demo/repos")) return json("[{\"name\":\"engine\"}]");
            if (path.endsWith("/commits")) return json("[{\"sha\":\"abc\"}]");
            return json("{\"files\":[{\"filename\":\"src/clock.ts\",\"patch\":\"+code\"},"
                    + "{\"filename\":\"package-lock.json\",\"patch\":\"+generated\"},"
                    + "{\"filename\":\"nested/PNPM-LOCK.YAML\",\"patch\":\"+generated\"},"
                    + "{\"filename\":\"Cargo.lock\",\"patch\":\"+generated\"},"
                    + "{\"filename\":\"lockfile.json\",\"patch\":\"+generated\"},"
                    + "{\"filename\":\"config.json\",\"patch\":\"+config\"}]}");
        });
        Map<String, Long> bytes = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        assertEquals(Map.of("TypeScript", 4L, "JSON", 6L), bytes);
        List<Item> code = WeeklyFocus.compute(new Data(List.of(), List.of(), null), Set.of(), Mode.CODE, 5, bytes);
        assertEquals(Set.of("TypeScript", "JSON"), Set.copyOf(code.stream().map(Item::name).toList()));
    }

    @Test
    void sourceFilesNamedLockKeepTheirLanguage() {
        assertEquals("Rust", CodeLanguages.of("src/lock.rs"));
        assertEquals("Java", CodeLanguages.of("com/example/Lock.java"));
        assertEquals("Go", CodeLanguages.of("pkg/mutex_lock.go"));
        assertEquals("TypeScript", CodeLanguages.of("src/file-lock.ts"));
        assertEquals("Python", CodeLanguages.of("app/lock_manager.py"));
        assertEquals("Rust", CodeLanguages.of("src/lockfile.rs"));
        assertEquals(null, CodeLanguages.of("package-lock.json"));
        assertEquals(null, CodeLanguages.of("nested/PNPM-LOCK.YAML"));
        assertEquals(null, CodeLanguages.of("lockfile.json"));
        assertEquals(null, CodeLanguages.of("packages.lock.json"));
        assertEquals(null, CodeLanguages.of("npm-shrinkwrap.json"));
        assertEquals(null, CodeLanguages.of("Cargo.lock"));
        assertEquals("JSON", CodeLanguages.of("config.json"));
    }

    @Test
    void codeOnlyLanguageShowsUpThroughTheFocusSplit() {
        Map<String, Long> bytes = service(new ArrayList<>(), false).fetchWeeklyCodeBytes("demo")
                .block(Duration.ofSeconds(5));
        Data waka = new Data(List.of(new Item("Java", 100, "10 hrs")), List.of(), null);

        List<Item> code = WeeklyFocus.compute(waka, Set.of(), Mode.CODE, 5, bytes);
        List<Item> hybrid = WeeklyFocus.compute(waka, Set.of(), Mode.HYBRID, 5, bytes);

        assertEquals(List.of("Rust"), code.stream().map(Item::name).toList());
        assertEquals(Set.of("Rust", "Java"), Set.copyOf(hybrid.stream().map(Item::name).toList()));
    }

    private static GithubService customService(List<String> paths, java.util.function.Function<String, Mono<ClientResponse>> route) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            paths.add(request.url().getPath() + (request.url().getQuery() == null ? "" : "?" + request.url().getQuery()));
            return route.apply(request.url().getPath());
        });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE, CacheConfig.GITHUB_WEEKLY_CODE_FAILURE));
        return service;
    }

    @Test
    void caseVariantsShareOneCacheEntry() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, false);
        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        int calls = paths.size();

        service.fetchWeeklyCodeBytes("DEMO").block(Duration.ofSeconds(5));

        assertEquals(calls, paths.size());
    }

    @Test
    void lookAlikeNameDoesNotShareCacheEntryWithAsciiName() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, false);
        service.fetchWeeklyCodeBytes("\u212Aevin").block(Duration.ofSeconds(5));
        int calls = paths.size();

        service.fetchWeeklyCodeBytes("kevin").block(Duration.ofSeconds(5));

        assertTrue(paths.size() > calls);
    }

    @Test
    void emptyRepositoryDoesNotAbortTheFetch() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) {
                return json("[{\"name\":\"empty\",\"fork\":false},{\"name\":\"engine\",\"fork\":false}]");
            }
            if (path.equals("/repos/demo/empty/commits")) {
                return Mono.just(ClientResponse.create(HttpStatus.CONFLICT).build());
            }
            if (path.equals("/repos/demo/engine/commits")) {
                return json("[{\"sha\":\"abc\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"}]}");
        });

        Map<String, Long> bytes = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertEquals(Map.of("Rust", 15L), bytes);
    }

    @Test
    void forksDoNotCrowdOutOwnedRepositories() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) {
                return json("[{\"name\":\"engine\",\"fork\":false}]");
            }
            return json("[]");
        });

        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertTrue(paths.get(0).contains("per_page=" + GithubService.WEEKLY_CODE_REPO_PAGE), paths.get(0));
        assertTrue(GithubService.WEEKLY_CODE_REPO_PAGE > GithubService.WEEKLY_CODE_MAX_REPOS);
    }

    @Test
    void concurrentMissesShareOneUpstreamFetch() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, false);

        Mono<Map<String, Long>> a = service.fetchWeeklyCodeBytes("demo");
        Mono<Map<String, Long>> b = service.fetchWeeklyCodeBytes("DEMO");
        Mono.zip(a, b).block(Duration.ofSeconds(5));

        assertEquals(1, paths.stream().filter(p -> p.equals("/users/demo/repos")).count());
    }

    @Test
    void partialLanguageKeepsOnlyItsShareInCodeMode() {
        Data waka = new Data(List.of(new Item("Java", 100, "10 hrs")), List.of(), null);

        List<Item> code = WeeklyFocus.compute(waka, Set.of(), Mode.CODE, 5, Map.of("Java", 100L, "Markdown", 900L));

        Item java = code.stream().filter(i -> i.name().equals("Java")).findFirst().orElseThrow();
        Item md = code.stream().filter(i -> i.name().equals("Markdown")).findFirst().orElseThrow();
        assertEquals(73.0, java.percent(), 0.11);
        assertEquals(27.0, md.percent(), 0.11);
    }

    private static Mono<ClientResponse> jsonWithNext(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .header("Link", "<https://api.github.com/next?page=2>; rel=\"next\"")
                .body(body).build());
    }

    @Test
    void bashScriptsFollowTheIgnoredBashName() {
        GithubService service = customService(new ArrayList<>(), path -> {
            if (path.equals("/users/demo/repos")) return json("[{\"name\":\"engine\"}]");
            if (path.endsWith("/commits")) return json("[{\"sha\":\"abc\"}]");
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"+code\"},"
                    + "{\"filename\":\"build.bash\",\"patch\":\"+make\"}]}");
        });
        Map<String, Long> bytes = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        List<Item> code = WeeklyFocus.compute(new Data(List.of(), List.of(), null),
                WeeklyFocus.parseNames(WeeklyFocus.DEFAULT_IGNORED), Mode.CODE, 5, bytes);

        assertEquals(List.of("Rust"), code.stream().map(Item::name).toList());
    }

    @Test
    void repositoryListingContinuesPastAPageOfForks() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) {
                return paths.size() == 1 ? jsonWithNext("[{\"name\":\"copy\",\"fork\":true}]")
                        : json("[{\"name\":\"engine\",\"fork\":false}]");
            }
            if (path.endsWith("/commits")) return json("[{\"sha\":\"abc\"}]");
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"+code\"}]}");
        });

        assertEquals(Map.of("Rust", 4L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertTrue(paths.get(1).endsWith("&page=2"), paths.get(1));
    }

    @Test
    void forkPagesDoNotSpendCallsBeforeDiscoveredRepositoryCommits() {
        List<String> paths = java.util.Collections.synchronizedList(new ArrayList<>());
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) {
                return paths.size() == 1 ? jsonWithNext("[{\"name\":\"engine\",\"fork\":false}]")
                        : jsonWithNext("[{\"name\":\"copy\",\"fork\":true}]");
            }
            if (path.endsWith("/commits")) {
                return Mono.delay(Duration.ofMillis(100)).then(json("[{\"sha\":\"a\"},{\"sha\":\"b\"},{\"sha\":\"c\"}]"));
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"+code\"}]}");
        });

        assertEquals(Map.of("Rust", 12L), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(3, paths.stream().filter(p -> p.startsWith("/repos/demo/engine/commits/")).count(),
                paths.toString());
        assertTrue(paths.size() <= 12, paths.toString());
    }

    @Test
    void repositoryListingStopsOnceEnoughOwnedRepositoriesAreFound() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> path.equals("/users/demo/repos")
                ? jsonWithNext("[{\"name\":\"one\"},{\"name\":\"two\"},{\"name\":\"three\"},"
                        + "{\"name\":\"four\"},{\"name\":\"five\"}]")
                : json("[]"));

        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertEquals(1, paths.stream().filter(p -> p.startsWith("/users/demo/repos")).count());
    }

    @Test
    void commitFilesBeyondTheFirstPageAreCounted() {
        List<String> paths = new ArrayList<>();
        GithubService service = customService(paths, path -> {
            if (path.equals("/users/demo/repos")) return json("[{\"name\":\"engine\"}]");
            if (path.endsWith("/commits")) return json("[{\"sha\":\"abc\"}]");
            return paths.size() == 3
                    ? jsonWithNext("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"+code\"}]}")
                    : json("{\"files\":[{\"filename\":\"src/main.py\",\"patch\":\"+more\"}]}");
        });

        assertEquals(Map.of("Rust", 4L, "Python", 4L),
                service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        assertEquals(4, paths.size());
    }

    // ==================== REGRESSION TESTS FOR DEFECTS ====================

    /**
     * Reproduces: DataBufferLimitException wrapped in WebClientResponseException is not recognized
     * by isSkippableRepoError. The test configures a small maxInMemorySize so the first commit
     * exceeds the buffer limit, while the second commit is small and valid. Without the fix, the
     * entire fetch returns empty map instead of skipping the oversized commit and processing the
     * valid one.
     */
    @Test
    void oversizedCommitIsSkippedAndValidCommitsAreProcessed() {
        List<String> paths = new ArrayList<>();
        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(c -> c.defaultCodecs().maxInMemorySize(64)).build();
        WebClient.Builder builder = WebClient.builder()
                .exchangeStrategies(strategies)
                .exchangeFunction(request -> {
                    String path = request.url().getPath();
                    paths.add(path);
                    if (path.equals("/users/demo/repos")) {
                        return json("[{\"name\":\"engine\",\"fork\":false}]");
                    }
                    if (path.equals("/repos/demo/engine/commits")) {
                        return json("[{\"sha\":\"big\"},{\"sha\":\"small\"}]");
                    }
                    if (path.equals("/repos/demo/engine/commits/big")) {
                        // Large JSON body > 64 bytes - will trigger DataBufferLimitException
                        String largePatch = "+" + "x".repeat(200);
                        String body = "{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + largePatch + "\"}]}";
                        return Mono.just(ClientResponse.create(HttpStatus.OK, strategies)
                                .header("Content-Type", "application/json").body(body).build());
                    }
                    if (path.equals("/repos/demo/engine/commits/small")) {
                        // Small valid commit
                        return json("{\"files\":[{\"filename\":\"src/main.rs\",\"patch\":\"+fn main() {}\"}]}");
                    }
                    return json("{}");
                });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE));

        Map<String, Long> bytes = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        // Should skip the oversized commit and process the valid one
        assertNotNull(bytes);
        assertFalse(bytes.isEmpty(), "Valid commit should be processed despite oversized commit");
        // "+fn main() {}" = 12 bytes (without + prefix)
        assertEquals(Map.of("Rust", 12L), bytes);
    }

    /**
     * Reproduces: Merge commits (with parents.size() > 1) are not filtered, causing double
     * counting of diffs. The merge commit's diff against its first parent re-counts lines from
     * individual commits already in the 8-commit window.
     */
    @Test
    void mergeCommitsAreFilteredOut() {
        List<String> paths = new ArrayList<>();
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            paths.add(path);
            if (path.equals("/users/demo/repos")) {
                return json("[{\"name\":\"engine\",\"fork\":false}]");
            }
            if (path.equals("/repos/demo/engine/commits")) {
                // Return 3 commits: 2 regular + 1 merge commit (parents.size() = 2)
                return json("[" +
                        "{\"sha\":\"regular1\",\"parents\":[{\"sha\":\"base\"}]}," +
                        "{\"sha\":\"merge\",\"parents\":[{\"sha\":\"regular1\"},{\"sha\":\"regular2\"}]}," +
                        "{\"sha\":\"regular2\",\"parents\":[{\"sha\":\"base\"}]}" +
                        "]");
            }
            if (path.equals("/repos/demo/engine/commits/regular1")) {
                return json("{\"files\":[{\"filename\":\"src/a.rs\",\"patch\":\"+line1\\n+line2\"}]}");
            }
            if (path.equals("/repos/demo/engine/commits/merge")) {
                // Merge commit diff - would double count if not filtered
                return json("{\"files\":[{\"filename\":\"src/b.rs\",\"patch\":\"+merged\"}]}");
            }
            if (path.equals("/repos/demo/engine/commits/regular2")) {
                return json("{\"files\":[{\"filename\":\"src/c.rs\",\"patch\":\"+line3\"}]}");
            }
            return json("{}");
        });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE));

        Map<String, Long> bytes = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        // Should only count regular1 and regular2, NOT the merge commit
        // regular1: "+line1\n+line2" -> "line1" (5) + "line2" (5) = 10 bytes
        // regular2: "+line3" -> "line3" (5) = 5 bytes
        // Total: 15 bytes (merge commit's "+merged" -> "merged" (6) should be excluded)
        assertEquals(Map.of("Rust", 15L), bytes);
    }

    /**
     * Reproduces: fetchWeeklyCodeBytes returns a mutable HashMap that is stored directly in
     * the cache. External mutation of the returned map corrupts the shared cache entry.
     */
    @Test
    void returnedMapIsImmutableAndDoesNotCorruptCache() {
        List<String> paths = new ArrayList<>();
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            paths.add(path);
            if (path.equals("/users/demo/repos")) {
                return json("[{\"name\":\"engine\",\"fork\":false}]");
            }
            if (path.equals("/repos/demo/engine/commits")) {
                return json("[{\"sha\":\"abc\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"}]}");
        });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE));

        Map<String, Long> firstCall = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        assertNotNull(firstCall);
        assertEquals(Map.of("Rust", 15L), firstCall);

        // Attempt to mutate the returned map - should fail for immutable map
        assertThrows(UnsupportedOperationException.class, () -> firstCall.put("Java", 999L));

        // Second call should return original data, not corrupted
        Map<String, Long> secondCall = service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        assertNotNull(secondCall);
        assertEquals(Map.of("Rust", 15L), secondCall, "Cache should not be corrupted by external mutation");
    }
}
