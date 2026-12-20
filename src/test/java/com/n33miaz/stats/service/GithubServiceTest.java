package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.test.util.ReflectionTestUtils;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.GithubContributionResponse;

import reactor.core.publisher.Mono;

class GithubServiceTest {
    @ParameterizedTest
    @ValueSource(strings = { "upstream", "fresh", "shadow" })
    void missingCalendarIsIgnoredAndCanBeRetried(String source) {
        String user = "demo-user";
        GithubContributionResponse invalid = new GithubContributionResponse(new GithubContributionResponse.Data(null));
        GithubContributionResponse valid = new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(List.of())))));
        var cacheManager = new ConcurrentMapCacheManager(CacheConfig.GITHUB_CONTRIB, CacheConfig.GITHUB_CONTRIB_FALLBACK);
        Cache fresh = cacheManager.getCache(CacheConfig.GITHUB_CONTRIB);
        Cache shadow = cacheManager.getCache(CacheConfig.GITHUB_CONTRIB_FALLBACK);
        GithubContributionResponse cachedFresh = "fresh".equals(source) ? invalid : null;
        GithubContributionResponse cachedShadow = "shadow".equals(source) ? invalid : null;
        if (cachedFresh != null) {
            fresh.put(user, cachedFresh);
        }
        if (cachedShadow != null) {
            shadow.put(user, cachedShadow);
        }
        AtomicInteger requests = new AtomicInteger();
        WebClient webClient = WebClient.builder().baseUrl("https://github.example")
                .exchangeFunction(request -> {
                    if (requests.getAndIncrement() > 0) {
                        return jsonResponse("""
                                {"data":{"user":{"contributionsCollection":{"contributionCalendar":{"weeks":[]}}}}}
                                """);
                    }
                    if ("shadow".equals(source)) {
                        return Mono.just(ClientResponse.create(HttpStatus.BAD_GATEWAY).build());
                    }
                    return jsonResponse("""
                            {"data":{"user":null}}
                            """);
                }).build();
        GithubService service = new GithubService(WebClient.builder(), "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "webClient", webClient);
        ReflectionTestUtils.setField(service, "cacheManager", cacheManager);

        assertNull(service.fetchContributions(user).block(Duration.ofSeconds(2)));
        assertEquals(cachedFresh, fresh.get(user, GithubContributionResponse.class));
        assertEquals(cachedShadow, shadow.get(user, GithubContributionResponse.class));
        assertEquals(valid, service.fetchContributions(user).block(Duration.ofSeconds(2)));
        assertEquals(valid, fresh.get(user, GithubContributionResponse.class));
        assertEquals(valid, shadow.get(user, GithubContributionResponse.class));
    }

    private static Mono<ClientResponse> jsonResponse(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body(body)
                .build());
    }

    @Test
    void streakIgnoresCalendarDaysAfterRequestDateWhenRequestCrossesUtcMidnight() {
        var client = WebClient.builder().exchangeFunction(request -> jsonResponse("""
                {"data":{"user":{"contributionsCollection":{"contributionCalendar":{
                  "weeks":[{"contributionDays":[
                    {"date":"2026-05-31","contributionCount":2},
                    {"date":"2026-06-01","contributionCount":4},
                    {"date":"2026-06-02","contributionCount":0}]}]}}}}}
                """)).build();
        var service = new GithubService(WebClient.builder(), "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "webClient", client);
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_CONTRIB, CacheConfig.GITHUB_CONTRIB_FALLBACK,
                        CacheConfig.GITHUB_STREAK, CacheConfig.GITHUB_STREAK_FALLBACK));
        var requestTime = java.time.ZonedDateTime.parse("2026-06-01T23:59:59Z");

        var stats = service.fetchStreakStats("demo-user", requestTime).block(Duration.ofSeconds(2));

        assertEquals(2, stats.currentStreak());
    }

    @Test
    void missingCalendarUsesLastGoodCalendarWithoutRefreshingIt() {
        String user = "demo-user";
        var caches = new ConcurrentMapCacheManager(CacheConfig.GITHUB_CONTRIB, CacheConfig.GITHUB_CONTRIB_FALLBACK);
        var requests = new AtomicInteger();
        var client = WebClient.builder().exchangeFunction(request -> requests.getAndIncrement() == 0
                ? jsonResponse("""
                        {"data":{"user":{"contributionsCollection":{"contributionCalendar":{
                          "weeks":[{"contributionDays":[{"date":"2026-11-28","contributionCount":3}]}]}}}}}
                        """)
                : jsonResponse("""
                        {"data":null,"errors":[{"message":"Calendar temporarily unavailable"}]}
                        """)).build();
        var service = new GithubService(WebClient.builder(), "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "webClient", client);
        ReflectionTestUtils.setField(service, "cacheManager", caches);

        var previous = service.fetchContributions(user).block(Duration.ofSeconds(2));
        assertEquals(3, previous.calendarWeeks().getFirst().contributionDays().getFirst().contributionCount());
        caches.getCache(CacheConfig.GITHUB_CONTRIB).evict(user);

        assertEquals(previous, service.fetchContributions(user).block(Duration.ofSeconds(2)));
        assertNull(caches.getCache(CacheConfig.GITHUB_CONTRIB).get(user));
        assertEquals(previous, caches.getCache(CacheConfig.GITHUB_CONTRIB_FALLBACK).get(user).get());
    }
}
