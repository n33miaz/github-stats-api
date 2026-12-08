package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class SvgServiceGraphAxisTest {

    private static String renderWeek(int[] counts) {
        return renderWeek(counts, new WakaTimeSummaryResponse(List.of()));
    }

    private static String renderWeek(int[] counts, WakaTimeSummaryResponse waka) {
        LocalDate end = LocalDate.of(2026, 12, 7);
        List<GithubContributionResponse.ContributionDay> days = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            days.add(new GithubContributionResponse.ContributionDay(
                    end.minusDays(counts.length - 1 - i).toString(), counts[i], "#000"));
        }
        var gh = new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(
                                List.of(new GithubContributionResponse.Week(days)))))));
        SvgService svg = new SvgService(Clock.fixed(Instant.parse("2026-12-07T23:00:00Z"), ZoneId.of("America/Sao_Paulo")));
        return svg.generateContributionGraph(gh, waka, new HashMap<>(), true,
                "demo", 7, end, true);
    }

    @Test
    void commitAxisUsesRoundSteps() {
        assertEquals(800, SvgService.niceCommitAxis(703, 4));
        assertEquals(8, SvgService.niceCommitAxis(0, 4));
        assertEquals(40, SvgService.niceCommitAxis(40, 4));
        assertEquals(100, SvgService.niceCommitAxis(82, 4));
    }

    @Test
    void hoursAxisUsesRoundSteps() {
        assertEquals(8 * 3600.0, SvgService.niceHoursAxis(6 * 3600 + 54 * 60, 4));
        assertEquals(3600.0, SvgService.niceHoursAxis(0, 4));
        assertEquals(2 * 3600.0, SvgService.niceHoursAxis(5000, 4));
    }

    @Test
    void hourTicksKeepTheirMinutes() {
        LocalDate end = LocalDate.of(2026, 12, 7);
        var waka = new WakaTimeSummaryResponse(List.of(new WakaTimeSummaryResponse.Summary(
                new WakaTimeSummaryResponse.GrandTotal(3601.0, "1 hr"),
                new WakaTimeSummaryResponse.Range(end.toString()))));
        String svg = renderWeek(new int[] { 1, 2, 3, 4, 5, 6, 7 }, waka);
        Matcher m = Pattern.compile("text-anchor='start' class='axis-text'>([^</]+)<").matcher(svg);
        List<String> ticks = new ArrayList<>();
        while (m.find()) ticks.add(m.group(1));
        assertEquals(List.of("0m", "30m", "1h", "1h 30m", "2h"), ticks);
    }

    @Test
    void renderedAxisLabelsAreRound() {
        String svg = renderWeek(new int[] { 23, 40, 67, 197, 494, 703, 82 });
        Matcher m = Pattern.compile("text-anchor='end' class='axis-text'>(\\d+)<").matcher(svg);
        List<String> ticks = new ArrayList<>();
        while (m.find()) ticks.add(m.group(1));
        assertEquals(List.of("0", "200", "400", "600", "800"), ticks);
    }
}
