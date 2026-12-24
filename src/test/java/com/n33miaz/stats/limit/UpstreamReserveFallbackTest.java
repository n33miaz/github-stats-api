package com.n33miaz.stats.limit;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.service.ListenBrainzService;
import com.n33miaz.stats.service.SourceHealthTracker;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.WakaTimeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A real service on a counting stub: with the budget at the owner's reserve, guests get cached output. */
class UpstreamReserveFallbackTest {

    private static final String BASE_URL = "http://wakatime.example.test/api/v1";

    private final AtomicInteger upstreamCalls = new AtomicInteger();
    private UsageLimitProperties properties;
    private UpstreamBudget budget;
    private UsageGuard guard;
    private SimpleCacheManager caches;
    private WakaTimeService service;

    @BeforeEach
    void setUp() {
        properties = UsageGuardTest.limits(30, 60, Map.of(UpstreamBudget.Provider.WAKATIME, 10,
                UpstreamBudget.Provider.LISTENBRAINZ, 10));
        budget = new UpstreamBudget(properties, Clock.systemUTC());
        guard = new UsageGuard(new AllowedUsers("owner-demo,guest-demo", "", 10), budget, properties,
                Clock.systemUTC());
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            upstreamCalls.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("{\"data\":{\"text\":\"12 hrs\",\"total_seconds\":43200}}")
                    .build());
        });
        service = new WakaTimeService(builder, BASE_URL, Clock.systemUTC(), budget, guard);
        caches = (SimpleCacheManager) new CacheConfig().cacheManager();
        caches.initializeCaches();
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "cacheManager", caches);
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void commitCallDeniedMidFetchDoesNotCacheZeroCommits() {
        UsageLimitProperties github = UsageGuardTest.limits(30, 60, Map.of(UpstreamBudget.Provider.GITHUB, 2));
        UpstreamBudget githubBudget = new UpstreamBudget(github, Clock.systemUTC());
        UsageGuard githubGuard = new UsageGuard(new AllowedUsers("owner-demo,guest-demo", "", 10), githubBudget,
                github, Clock.systemUTC());
        ExchangeFunction stub = request -> {
            upstreamCalls.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("""
                            {"data":{"user":{"contributionsCollection":{"contributionCalendar":{"totalContributions":1}},
                            "repositories":{"nodes":[]},"pullRequests":{"totalCount":0},"issues":{"totalCount":0},
                            "followers":{"totalCount":0},"repositoriesContributedTo":{"totalCount":0}}}}""")
                    .build());
        };
        GithubService githubService = new GithubService(WebClient.builder().exchangeFunction(stub), "t",
                "http://github.example.test", Clock.systemUTC(), githubBudget, githubGuard);
        ReflectionTestUtils.setField(githubService, "webClient", WebClient.builder().exchangeFunction(stub)
                .baseUrl("http://github.example.test/graphql")
                .filter(githubBudget.meter(UpstreamBudget.Provider.GITHUB, "http://github.example.test"))
                .build());
        ReflectionTestUtils.setField(githubService, "cacheManager", caches);

        as("guest-demo");
        var served = githubService.fetchUserStats("guest-demo").blockOptional();

        assertThat(served).isEmpty();
        assertThat(upstreamCalls).hasValue(1);
        assertThat(caches.getCache(CacheConfig.GITHUB_STATS).get("guest-demo")).isNull();
    }

    @Test
    void guestGetsTheCachedCardWithoutAnUpstreamCall() {
        WakaTimeService.Timed<WakaTimeAllTimeResponse> stale = new WakaTimeService.Timed<>(
                new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("3 hrs", 10800)), Instant.now());
        caches.getCache(CacheConfig.WAKATIME_ALL_TIME_FALLBACK).put("guest-demo", stale);
        reachReserve();

        as("guest-demo");
        var served = service.getAllTimeStats("guest-demo").block();

        assertThat(served).isEqualTo(stale);
        assertThat(upstreamCalls).hasValue(0);
    }

    @Test
    void guestWithoutCachedDataGetsThePlaceholder() {
        reachReserve();

        as("guest-demo");

        var served = service.getAllTimeStats("guest-demo").block();

        assertThat(served.data()).isNull();
        assertThat(served.retryAt()).isNotNull();
        assertThat(upstreamCalls).hasValue(0);
    }

    @Test
    void guestOverThePerUserLimitGetsTheCachedCard() {
        WakaTimeService.Timed<WakaTimeAllTimeResponse> stale = new WakaTimeService.Timed<>(
                new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("3 hrs", 10800)), Instant.now());
        caches.getCache(CacheConfig.WAKATIME_ALL_TIME_FALLBACK).put("guest-demo", stale);
        for (int i = 0; i < properties.userRequestsPerMinute(); i++) {
            as("guest-demo");
            guard.admit(UpstreamBudget.Provider.WAKATIME);
        }

        as("guest-demo");
        var served = service.getAllTimeStats("guest-demo").block();

        assertThat(served).isEqualTo(stale);
        assertThat(upstreamCalls).hasValue(0);
    }

    @Test
    void aSkippedCallIsNotReportedAsASourceFailure() {
        SourceHealthTracker health = new SourceHealthTracker(Clock.systemUTC(), StatusProperties.defaults(),
                new AllowedUsers("owner-demo,guest-demo", "", 10));
        ReflectionTestUtils.setField(service, "sourceHealth", health);
        reachReserve();

        as("guest-demo");
        service.getAllTimeStats("guest-demo").blockOptional();

        assertThat(health.report().sources().get("wakatime").lastFailureAt()).isNull();
    }

    @Test
    void listenBrainzIsMeteredAndKeptForTheOwner() {
        ListenBrainzService music = new ListenBrainzService(listenBrainzStub(), Clock.systemUTC(),
                ListenBrainzProperties.defaults().withUser("listener-demo"), budget, guard);
        ReflectionTestUtils.setField(music, "cacheManager", caches);

        as("guest-demo");
        music.getDashboardData("guest-demo", "7day").block();
        assertThat(budget.used(UpstreamBudget.Provider.LISTENBRAINZ)).isPositive();

        for (int i = 0; i < 10; i++) {
            budget.record(UpstreamBudget.Provider.LISTENBRAINZ);
        }
        caches.getCacheNames().forEach(name -> caches.getCache(name).clear());
        upstreamCalls.set(0);

        as("guest-demo");
        assertThat(music.getDashboardData("guest-demo", "7day").block()).isNotNull();
        assertThat(upstreamCalls).hasValue(0);
    }

    private WebClient.Builder listenBrainzStub() {
        return WebClient.builder().exchangeFunction(request -> {
            upstreamCalls.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("{\"payload\":{\"count\":0,\"listens\":[]}}")
                    .build());
        });
    }

    @Test
    void ownerStillReachesTheUpstreamAndIsCounted() {
        reachReserve();

        as("owner-demo");
        var served = service.getAllTimeStats("owner-demo").block();

        assertThat(served.data().data().text()).isEqualTo("12 hrs");
        assertThat(upstreamCalls).hasValue(1);
        assertThat(budget.used(UpstreamBudget.Provider.WAKATIME)).isEqualTo(6);
    }

    @Test
    void guestReachesTheUpstreamWhileTheSharedBudgetLasts() {
        as("guest-demo");

        assertThat(service.getAllTimeStats("guest-demo").block()).isNotNull();
        assertThat(upstreamCalls).hasValue(1);
    }

    private void reachReserve() {
        for (int i = 0; i < 5; i++) {
            budget.record(UpstreamBudget.Provider.WAKATIME);
        }
    }

    private static void as(String user) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/stats");
        request.addParameter("username", user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
