package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.StreakStatsDto;

import reactor.core.publisher.Mono;

class TodayInLocalZoneTest {

    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    /** 2026-03-11T01:00Z is 2026-03-10 22:00 in Sao Paulo. */
    private static final Clock LOCAL_2200 = Clock.fixed(Instant.parse("2026-03-11T01:00:00Z"), SAO_PAULO);

    /** 2027-01-01T01:00Z is 2026-12-31 22:00 in Sao Paulo. */
    private static final Clock NEW_YEARS_EVE_2200 = Clock.fixed(Instant.parse("2027-01-01T01:00:00Z"), SAO_PAULO);

    @Test
    void wakaTimeAsksForTheLocalDateAt2200Local() {
        AtomicReference<URI> requested = new AtomicReference<>();
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            requested.set(request.url());
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body("{\"data\":[]}")
                    .build());
        });
        WakaTimeService service = new WakaTimeService(builder, LOCAL_2200);
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());

        Mono<?> call = ReflectionTestUtils.invokeMethod(service, "fetchDailySummariesFromApi", "someone", 7, "someone_7");
        call.block();

        var query = UriComponentsBuilder.fromUri(requested.get()).build().getQueryParams();
        assertEquals("2026-03-10", query.getFirst("end"));
        assertEquals("2026-03-03", query.getFirst("start"));
    }

    @Test
    void githubStreakUsesTheLocalYearOnNewYearsEveAt2200Local() {
        StreakStatsDto stats = calculateStreak(
                new GithubContributionResponse.ContributionDay("2026-12-30", 3, "#000"),
                new GithubContributionResponse.ContributionDay("2026-12-31", 2, "#000"));

        assertEquals(5, stats.currentYearCommits());
        assertEquals(2, stats.currentStreak());
    }

    @ParameterizedTest
    @CsvSource({"0, 2, Dec 30 - Dec 31", "4, 3, Dec 30 - Jan 01"})
    void githubStreakAcceptsLatestUtcDayOnNewYearsEve(
            int januaryContributions, int expectedStreak, String expectedRange) {
        StreakStatsDto stats = calculateStreak(
                new GithubContributionResponse.ContributionDay("2026-12-30", 3, "#000"),
                new GithubContributionResponse.ContributionDay("2026-12-31", 2, "#000"),
                new GithubContributionResponse.ContributionDay("2027-01-01", januaryContributions, "#000"));

        assertEquals(5, stats.currentYearCommits());
        assertEquals(expectedStreak, stats.currentStreak());
        assertEquals(expectedRange, stats.currentStreakRange());
    }

    private StreakStatsDto calculateStreak(GithubContributionResponse.ContributionDay... days) {
        GithubService service = new GithubService(WebClient.builder(), "test-token", NEW_YEARS_EVE_2200);
        var response = new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(
                                List.of(new GithubContributionResponse.Week(List.of(days))))))));

        return ReflectionTestUtils.invokeMethod(service, "calculateStreak", response);
    }

    @Test
    void svgChartWindowEndsOnTheLocalDateAt2200Local() {
        SvgService service = new SvgService(LOCAL_2200);

        List<?> stats = ReflectionTestUtils.invokeMethod(service, "mergeData", null, null, 7);

        assertEquals(7, stats.size());
        assertEquals("2026-03-10", ReflectionTestUtils.invokeMethod(stats.get(6), "date"));
    }
}
