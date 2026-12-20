package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    @Test
    void hiddenHoursLeaveOnlyTheCommits() {
        String out = svg.generateContributionGraph(commits(), hours(), new HashMap<>(), false, "demo", 7, false);

        assertFalse(out.contains("39d353"), out);
        assertFalse(out.contains("Coding Time"), out);
        assertFalse(out.contains("Time: "), out);
        assertFalse(out.contains("text-anchor='start' class='axis-text'>0m<"), out);
        assertFalse(out.contains("#ffffff"), out);
        // area and commits line only, one point per day
        assertEquals(2, count(out, "<path d="));
        assertEquals(7, count(out, "class=\"point-group\""));
        assertTrue(out.contains("My Profile Commits"), out);
        assertTrue(out.contains("Commits: 10"), out);
    }

    @Test
    void hoursColourPaintsLineLegendAndPoints() {
        String out = svg.generateContributionGraph(commits(), hours(), new HashMap<>(Map.of("hours_color", "ff0000")),
                false, "demo", 7);

        assertFalse(out.contains("39d353"), out);
        assertTrue(out.contains("stroke=\"#ff0000\""), out);
        assertTrue(out.contains("rx=\"2\" fill=\"#ff0000\""), out);
        assertTrue(out.contains("fill=\"#ff0000\" stroke="), out);
        assertTrue(out.contains("fill='#ff0000'>Time: "), out);
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }
}
