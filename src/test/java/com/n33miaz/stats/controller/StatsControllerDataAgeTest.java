package com.n33miaz.stats.controller;

import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.WakaTimeService.Timed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StatsControllerDataAgeTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String COMMITS_VALUE = "class=\"stat-value\">120</text>";
    private static final GithubService.StatsData STATS =
            new GithubService.StatsData(120, 150, 8, 30, 5, new GithubService.Rank("A", 40));
    private static final WakaTimeAllTimeResponse ALL_TIME =
            new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("12 hrs 34 mins", 45240));
    private static final WakaTimeStatsResponse WEEKLY = new WakaTimeStatsResponse(new WakaTimeStatsResponse.Data(
            List.of(new WakaTimeStatsResponse.Item("Java", 100, "3 hrs")), List.of(), "3 hrs"));

    private final Clock wakaClock = mock(Clock.class);
    private final WakaTimeService wakaTimeService = new WakaTimeService(
            org.springframework.web.reactive.function.client.WebClient.builder(), wakaClock);
    private final GithubService githubService = mock(GithubService.class);
    private WakaTimeService wakaMock;
    private StatsController controller;

    @BeforeEach
    void setUp() {
        when(wakaClock.instant()).thenReturn(NOW);
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(STATS));
        when(githubService.fetchStreakStats(anyString(), any()))
                .thenReturn(Mono.just(new StreakStatsDto(35, 2, "May 31 - Jun 1", 4, "May 1 - May 4")));
        when(githubService.fetchTopLanguages(anyString())).thenReturn(Mono.just(
                List.of(new GithubService.LanguageStat("Java", "b07219", 1000, 100))));
        wakaMock = mock(WakaTimeService.class);
        when(wakaMock.dataAgeNotice(any())).thenAnswer(inv -> wakaTimeService.dataAgeNotice(inv.getArgument(0)));
        when(wakaMock.timeUntilStale(any())).thenAnswer(inv -> wakaTimeService.timeUntilStale(inv.getArgument(0)));

        controller = new StatsController();
        ReflectionTestUtils.setField(controller, "svgService", new SvgService(CLOCK));
        ReflectionTestUtils.setField(controller, "githubService", githubService);
        ReflectionTestUtils.setField(controller, "wakaTimeService", wakaMock);
        ReflectionTestUtils.setField(controller, "clock", CLOCK);
    }

    private ResponseEntity<String> statsCard(Instant fetchedAt) {
        when(wakaMock.getAllTimeStats(anyString())).thenReturn(Mono.just(new Timed<>(ALL_TIME, fetchedAt)));
        ResponseEntity<String> response = controller
                .getGithubStats(null, "someuser", null, null, null, null, null, null, false, null, null, java.util.Map.of()).block();
        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response;
    }

    @Test
    void staleStatsCardShowsDataAgeNotice() {
        Instant old = NOW.minus(Duration.ofDays(20));

        var response = statsCard(old);

        assertThat(response.getBody()).contains("class=\"data-age\"").contains("data from ").contains("12 hrs 34 mins");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=3600");
    }

    @Test
    void freshStatsCardHasNoNotice() {
        var response = statsCard(NOW.minus(Duration.ofMinutes(10)));

        assertThat(response.getBody()).contains(COMMITS_VALUE, "12 hrs 34 mins")
                .doesNotContain("data-age", "data from");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=3600");
    }

    @Test
    void statsCacheExpiresBeforeTheNoticeAppears() {
        var response = statsCard(NOW.minus(Duration.ofDays(1)).plusMillis(1250));

        assertThat(response.getBody()).contains(COMMITS_VALUE, "12 hrs 34 mins").doesNotContain("data-age");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=1");

        var threshold = statsCard(NOW.minus(Duration.ofDays(1)));
        assertThat(threshold.getBody()).doesNotContain("data-age");
        assertThat(threshold.getHeaders().getCacheControl()).isEqualTo("public, max-age=0");
    }

    @Test
    void statsShowsNoticeWhenDataBecomesStaleWhileWaitingForGitHub() throws Exception {
        GithubService githubService = mock(GithubService.class);
        Sinks.One<GithubService.StatsData> pendingStats = Sinks.one();
        when(githubService.fetchUserStats("someuser")).thenReturn(pendingStats.asMono());
        ReflectionTestUtils.setField(controller, "githubService", githubService);
        when(wakaMock.getAllTimeStats("someuser")).thenReturn(Mono.just(
                new Timed<>(ALL_TIME, NOW.minus(Duration.ofDays(1)).plusSeconds(1))));

        var pendingResponse = controller.getGithubStats(
                null, "someuser", null, null, null, null, null, null, false, null, null, java.util.Map.of()).toFuture();
        when(wakaClock.instant()).thenReturn(NOW.plusSeconds(2));
        assertThat(pendingStats.tryEmitValue(STATS)).isEqualTo(Sinks.EmitResult.OK);

        var response = pendingResponse.get(2, TimeUnit.SECONDS);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains(COMMITS_VALUE, "12 hrs 34 mins", "data from 2026-05-31");
    }

    @Test
    void combinedCacheExpiresAtTheEarliestNotice() {
        when(wakaMock.getAllTimeStats(anyString()))
                .thenReturn(Mono.just(new Timed<>(ALL_TIME, NOW.minus(Duration.ofDays(1)).plusSeconds(40))));
        var summary = new WakaTimeSummaryResponse.Summary(
                new WakaTimeSummaryResponse.GrandTotal(10800.0, "3 hrs"), new WakaTimeSummaryResponse.Range("2026-06-01"));
        when(wakaMock.getDailySummaries(eq("someuser"), eq(0), any())).thenReturn(Mono.just(new Timed<>(
                new WakaTimeSummaryResponse(List.of(summary)), NOW.minus(Duration.ofDays(1)).plusSeconds(15))));

        var response = controller.getCombinedStats(null, "someuser", null, null, null, null, null, null, false, null, null, java.util.Map.of()).block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains(COMMITS_VALUE, "12 hrs 34 mins", "3 hrs").doesNotContain("data-age");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=15");
    }

    @Test
    void statsCardWithoutCommitCountExpiresAtTheNextTry() {
        commitCountMissingUntil(NOW.plusSeconds(60));
        var response = statsCard(NOW.minus(Duration.ofMinutes(10)));
        assertThat(response.getBody()).contains("class=\"stat-value\">0</text>");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=60");

        commitCountMissingUntil(NOW.minusSeconds(1));
        assertThat(statsCard(NOW).getHeaders().getCacheControl()).isEqualTo("public, max-age=0");

        commitCountMissingUntil(NOW.plusSeconds(60));
        assertThat(statsCard(NOW.minus(Duration.ofDays(1)).plusSeconds(15)).getHeaders().getCacheControl())
                .as("the earliest expiry wins").isEqualTo("public, max-age=15");
    }

    @Test
    void combinedCardWithoutCommitCountExpiresAtTheNextTry() {
        commitCountMissingUntil(NOW.plusSeconds(60));
        when(wakaMock.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(wakaMock.getDailySummaries(eq("someuser"), eq(0), any())).thenReturn(Mono.empty());

        var response = controller.getCombinedStats(null, "someuser", null, null, null, null, null, null, false, null, null, java.util.Map.of()).block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=60");
    }

    private void commitCountMissingUntil(Instant retryAt) {
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(
                new GithubService.StatsData(0, 150, 8, 30, 5, new GithubService.Rank("B", 60), retryAt)));
    }

    @Test
    void staleLanguageCardShowsDataAgeNotice() {
        when(wakaMock.getWeeklyStats(anyString()))
                .thenReturn(Mono.just(new Timed<>(WEEKLY, NOW.minus(Duration.ofHours(30)))));

        ResponseEntity<String> response = controller
                .getLanguagesCard(null, "someuser", null, null, null, null, null, null, false, null, "grouped", null, null, null, java.util.Map.of()).block();

        assertThat(response).isNotNull();
        assertThat(response.getBody()).contains("class=\"data-age\"");
    }

    @Test
    void missingWakaTimeDataRendersWithoutNotice() {
        when(wakaMock.getAllTimeStats(anyString())).thenReturn(Mono.empty());

        ResponseEntity<String> response = controller
                .getGithubStats(null, "someuser", null, null, null, null, null, null, false, null, null, java.util.Map.of()).block();

        assertThat(response).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains(COMMITS_VALUE).doesNotContain("data-age", "data from");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=3600");
    }
}
