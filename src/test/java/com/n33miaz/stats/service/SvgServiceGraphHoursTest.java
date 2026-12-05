package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;

class SvgServiceGraphHoursTest {

    private final SvgService svg = new SvgService(
            Clock.fixed(Instant.parse("2026-03-15T15:00:00Z"), ZoneId.of("America/Sao_Paulo")));

    /** 11/03 puts the commit and hours points on the same spot, 12/03 has no coding time. */
    private static GithubContributionResponse commits() {
        List<GithubContributionResponse.ContributionDay> days = List.of(
                new GithubContributionResponse.ContributionDay("2026-03-10", 10, ""),
                new GithubContributionResponse.ContributionDay("2026-03-11", 5, ""),
                new GithubContributionResponse.ContributionDay("2026-03-12", 3, ""));
        return new GithubContributionResponse(new GithubContributionResponse.Data(new GithubContributionResponse.User(
                new GithubContributionResponse.ContributionsCollection(new GithubContributionResponse.ContributionCalendar(
                        List.of(new GithubContributionResponse.Week(days)))))));
    }

    private static WakaTimeSummaryResponse hours() {
        return new WakaTimeSummaryResponse(List.of(day("2026-03-10", 3600), day("2026-03-11", 18000),
                day("2026-03-13", 36000)));
    }

    private static WakaTimeSummaryResponse.Summary day(String date, double seconds) {
        return new WakaTimeSummaryResponse.Summary(new WakaTimeSummaryResponse.GrandTotal(seconds, ""),
                new WakaTimeSummaryResponse.Range(date));
    }

    private static String snapshot() throws IOException {
        return new String(new ClassPathResource("snapshots/graph-default.svg").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    @Test
    void defaultGraphMatchesSnapshot() throws IOException {
        String out = svg.generateContributionGraph(commits(), hours(), new HashMap<>(), false, "demo", 7);
        assertEquals(snapshot(), out);
    }
}
