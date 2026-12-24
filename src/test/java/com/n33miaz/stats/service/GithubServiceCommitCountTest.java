package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import com.n33miaz.stats.limit.UsageLimitProperties;
import com.n33miaz.stats.service.GithubService.StatsData;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

/** The commit count when the commit search fails, and requests that miss the cache together. */
class GithubServiceCommitCountTest {

    private static final String USER = "demo";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final WakaTimeServiceTests.MutableClock clock =
            new WakaTimeServiceTests.MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
    private final ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager();
    private final AtomicInteger graphQlCalls = new AtomicInteger();
    private final AtomicInteger searchCalls = new AtomicInteger();

    private Mono<ClientResponse> graphQl = Mono.defer(() -> json(statsBody(3)));
    private Mono<ClientResponse> search = Mono.defer(() -> json("{\"total_count\":500}"));

    private final GithubService service = service(null, null);

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = { "FORBIDDEN", "TOO_MANY_REQUESTS", "BAD_GATEWAY" })
    void failedSearchKeepsTheLastCommitCount(HttpStatus failure) {
        StatsData before = fetch();
        assertThat(before.commits()).isEqualTo(500);
        fresh().evict(USER);
        search = status(failure);
        graphQl = Mono.defer(() -> json(statsBody(4)));

        StatsData after = fetch();

        assertThat(after.commits()).isEqualTo(500);
        assertThat(after.prs()).isEqualTo(4);
        assertThat(after.rank().percentile()).isLessThan(before.rank().percentile());
        assertThat(shadow().get(USER, StatsData.class).commits()).isEqualTo(500);
    }

    @Test
    void failedRefreshKeepsTheLastCommitCount() {
        fetch();
        search = status(HttpStatus.FORBIDDEN);

        service.refreshUserStats(USER).block(TIMEOUT);

        assertThat(fresh().get(USER, StatsData.class).commits()).isEqualTo(500);
        assertThat(shadow().get(USER, StatsData.class).commits()).isEqualTo(500);
    }

    @Test
    void realZeroIsAValidLastCount() {
        search = Mono.defer(() -> json("{\"total_count\":0}"));

        fetch();

        assertThat(shadow().get(USER, StatsData.class).commits()).isZero();
        clock.advance(Duration.ofMinutes(30));
        fetch();
        assertThat(searchCalls).hasValue(1);
    }

    @Test
    void failedSearchWithoutAnEarlierCountIsKeptForAShortTimeOnly() {
        search = status(HttpStatus.FORBIDDEN);

        assertThat(fetch().prs()).isEqualTo(3);
        assertThat(shadow().get(USER)).isNull();
        fetch();
        assertThat(searchCalls).as("the incomplete answer is reused while it is recent").hasValue(1);

        search = Mono.defer(() -> json("{\"total_count\":500}"));
        clock.advance(Duration.ofMinutes(2));

        assertThat(fetch().commits()).isEqualTo(500);
        assertThat(shadow().get(USER, StatsData.class).commits()).isEqualTo(500);
        clock.advance(Duration.ofMinutes(2));
        fetch();
        assertThat(searchCalls).hasValue(2);
    }

    @Test
    void searchWithoutAnAnswerStillReturnsTheOtherNumbers() {
        search = Mono.never();

        StepVerifier.withVirtualTime(() -> service.fetchUserStats(USER))
                .thenAwait(Duration.ofSeconds(9))
                .assertNext(stats -> assertThat(stats.prs()).isEqualTo(3))
                .expectComplete()
                .verify(TIMEOUT);
        assertThat(shadow().get(USER)).isNull();
    }

    @Test
    void simultaneousRequestsShareOneUpstreamFetch() throws Exception {
        Sinks.One<ClientResponse> pending = Sinks.one();
        graphQl = pending.asMono();

        List<CompletableFuture<StatsData>> requests = IntStream.range(0, 10)
                .mapToObj(i -> service.fetchUserStats(USER).toFuture()).toList();
        pending.tryEmitValue(json(statsBody(3)).block());

        for (var request : requests) {
            assertThat(request.get(5, TimeUnit.SECONDS).commits()).isEqualTo(500);
        }
        assertThat(graphQlCalls).hasValue(1);
        assertThat(searchCalls).hasValue(1);
    }

    @Test
    void sharedFailureIsNotReusedByLaterRequests() throws Exception {
        Sinks.One<ClientResponse> pending = Sinks.one();
        graphQl = pending.asMono();
        var first = service.fetchUserStats(USER).toFuture();
        var second = service.fetchUserStats(USER).toFuture();
        pending.tryEmitValue(ClientResponse.create(HttpStatus.BAD_GATEWAY).build());
        assertThat(first.get(5, TimeUnit.SECONDS)).isNull();
        assertThat(second.get(5, TimeUnit.SECONDS)).isNull();
        assertThat(graphQlCalls).hasValue(1);

        graphQl = Mono.defer(() -> json(statsBody(3)));

        assertThat(fetch().commits()).isEqualTo(500);
    }

    @Test
    void ownerDoesNotShareTheRefusalOfAGuestFetch() throws Exception {
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5,
                Map.of(UpstreamBudget.Provider.GITHUB, 2), "X-Forwarded-For", 100, false);
        UpstreamBudget budget = new UpstreamBudget(limits, clock);
        UsageGuard guard = new UsageGuard(new AllowedUsers("demo,guest-demo", "", 10), budget, limits, clock);
        GithubService guarded = service(budget, guard);
        Sinks.One<ClientResponse> pending = Sinks.one();
        search = pending.asMono();

        bindRequest(true);
        var guest = guarded.fetchUserStats(USER).toFuture();
        assertThat(budget.reservedForOwner(UpstreamBudget.Provider.GITHUB)).isTrue();
        search = Mono.defer(() -> json("{\"total_count\":500}"));
        bindRequest(false);
        var owner = guarded.fetchUserStats(USER).toFuture();

        assertThat(owner.get(5, TimeUnit.SECONDS).commits()).isEqualTo(500);
        pending.tryEmitValue(json("{\"total_count\":500}").block());
        assertThat(guest.get(5, TimeUnit.SECONDS).commits()).isEqualTo(500);
        assertThat(graphQlCalls).hasValue(2);
    }

    private StatsData fetch() {
        return service.fetchUserStats(USER).block(TIMEOUT);
    }

    private Cache fresh() {
        return caches.getCache(CacheConfig.GITHUB_STATS);
    }

    private Cache shadow() {
        return caches.getCache(CacheConfig.GITHUB_STATS_FALLBACK);
    }

    private GithubService service(UpstreamBudget budget, UsageGuard guard) {
        GithubService created = new GithubService(WebClient.builder().exchangeFunction(request -> {
            searchCalls.incrementAndGet();
            return search;
        }), "test-token", GithubService.DEFAULT_REST_URL, clock, budget, guard);
        ReflectionTestUtils.setField(created, "webClient", WebClient.builder().exchangeFunction(request -> {
            graphQlCalls.incrementAndGet();
            return graphQl;
        }).build());
        ReflectionTestUtils.setField(created, "cacheManager", caches);
        return created;
    }

    private static void bindRequest(boolean guest) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/stats");
        request.addParameter("username", USER);
        if (guest) {
            request.addParameter("waka_user", "guest-demo");
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static Mono<ClientResponse> status(HttpStatus status) {
        return Mono.fromSupplier(() -> ClientResponse.create(status).build());
    }

    private static Mono<ClientResponse> json(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json").body(body).build());
    }

    private static String statsBody(int pullRequests) {
        return """
                {"data":{"user":{"pullRequests":{"totalCount":%d},"issues":{"totalCount":1},
                "repositoriesContributedTo":{"totalCount":1},"followers":{"totalCount":1},
                "contributionsCollection":{"contributionCalendar":{"totalContributions":900}},
                "repositories":{"nodes":[{"stargazers":{"totalCount":2}}]}}}}""".formatted(pullRequests);
    }
}
