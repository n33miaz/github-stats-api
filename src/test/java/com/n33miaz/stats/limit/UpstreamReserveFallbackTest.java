package com.n33miaz.stats.limit;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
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
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A real service on a counting stub: with the budget at the owner's reserve, guests get cached output. */
class UpstreamReserveFallbackTest {

    private static final String BASE_URL = "http://wakatime.example.test/api/v1";

    private final AtomicInteger upstreamCalls = new AtomicInteger();
    private UsageLimitProperties properties;
    private UpstreamBudget budget;
    private SimpleCacheManager caches;
    private WakaTimeService service;

    @BeforeEach
    void setUp() {
        properties = UsageGuardTest.limits(30, 60, Map.of(UpstreamBudget.Provider.WAKATIME, 10));
        budget = new UpstreamBudget(properties, Clock.systemUTC());
        UsageGuard guard = new UsageGuard(new AllowedUsers("owner-demo,guest-demo", "", 10), budget, properties,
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
    void guestGetsTheCachedCardWithoutAnUpstreamCall() {
        WakaTimeAllTimeResponse stale = new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("3 hrs", 10800));
        caches.getCache(CacheConfig.WAKATIME_ALL_TIME_FALLBACK).put("guest-demo", stale);
        reachReserve();

        as("guest-demo");
        WakaTimeAllTimeResponse served = service.getAllTimeStats("guest-demo").block();

        assertThat(served).isEqualTo(stale);
        assertThat(upstreamCalls).hasValue(0);
    }

    @Test
    void guestWithoutCachedDataGetsThePlaceholder() {
        reachReserve();

        as("guest-demo");

        assertThat(service.getAllTimeStats("guest-demo").blockOptional()).isEmpty();
        assertThat(upstreamCalls).hasValue(0);
    }

    @Test
    void ownerStillReachesTheUpstreamAndIsCounted() {
        reachReserve();

        as("owner-demo");
        WakaTimeAllTimeResponse served = service.getAllTimeStats("owner-demo").block();

        assertThat(served.data().text()).isEqualTo("12 hrs");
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
