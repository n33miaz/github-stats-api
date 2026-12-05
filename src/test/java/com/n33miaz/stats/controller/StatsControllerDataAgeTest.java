package com.n33miaz.stats.controller;

import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.WakaTimeService.Timed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StatsControllerDataAgeTest {

    private static final GithubService.StatsData STATS =
            new GithubService.StatsData(120, 150, 8, 30, 5, new GithubService.Rank("A", 40));
    private static final WakaTimeAllTimeResponse ALL_TIME =
            new WakaTimeAllTimeResponse(new WakaTimeAllTimeResponse.Data("12 hrs 34 mins", 45240));
    private static final WakaTimeStatsResponse WEEKLY = new WakaTimeStatsResponse(new WakaTimeStatsResponse.Data(
            List.of(new WakaTimeStatsResponse.Item("Java", 100, "3 hrs")), List.of(), "3 hrs"));

    private final WakaTimeService wakaTimeService = new WakaTimeService(
            org.springframework.web.reactive.function.client.WebClient.builder(), java.time.Clock.systemUTC());
    private WakaTimeService wakaMock;
    private StatsController controller;

    @BeforeEach
    void setUp() {
        GithubService githubService = mock(GithubService.class);
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(STATS));
        when(githubService.fetchTopLanguages(anyString())).thenReturn(Mono.just(
                List.of(new GithubService.LanguageStat("Java", "b07219", 1000, 100))));
        wakaMock = mock(WakaTimeService.class);
        when(wakaMock.dataAgeNotice(any())).thenAnswer(inv -> wakaTimeService.dataAgeNotice(inv.getArgument(0)));

        controller = new StatsController();
        ReflectionTestUtils.setField(controller, "svgService", new SvgService(java.time.Clock.systemUTC()));
        ReflectionTestUtils.setField(controller, "githubService", githubService);
        ReflectionTestUtils.setField(controller, "wakaTimeService", wakaMock);
    }

    private String statsCard(Instant fetchedAt) {
        when(wakaMock.getAllTimeStats(anyString())).thenReturn(Mono.just(new Timed<>(ALL_TIME, fetchedAt)));
        ResponseEntity<String> response = controller
                .getGithubStats("someuser", null, null, null, null, null, null, false, null).block();
        assertThat(response).isNotNull();
        return response.getBody();
    }

    @Test
    void staleStatsCardShowsDataAgeNotice() {
        Instant old = Instant.now().minus(Duration.ofDays(20));

        String svg = statsCard(old);

        assertThat(svg).contains("class=\"data-age\"").contains("data from ").contains("12 hrs 34 mins");
    }

    @Test
    void freshStatsCardHasNoNotice() {
        String svg = statsCard(Instant.now().minus(Duration.ofMinutes(10)));

        assertThat(svg).doesNotContain("data-age").doesNotContain("data from");
    }

    @Test
    void staleLanguageCardShowsDataAgeNotice() {
        when(wakaMock.getWeeklyStats(anyString()))
                .thenReturn(Mono.just(new Timed<>(WEEKLY, Instant.now().minus(Duration.ofHours(30)))));

        ResponseEntity<String> response = controller
                .getLanguagesCard("someuser", null, null, null, null, null, null, false, "grouped", null, null).block();

        assertThat(response).isNotNull();
        assertThat(response.getBody()).contains("class=\"data-age\"");
    }

    @Test
    void missingWakaTimeDataRendersWithoutNotice() {
        when(wakaMock.getAllTimeStats(anyString())).thenReturn(Mono.empty());

        ResponseEntity<String> response = controller
                .getGithubStats("someuser", null, null, null, null, null, null, false, null).block();

        assertThat(response).isNotNull();
        assertThat(response.getBody()).doesNotContain("data-age");
    }
}
