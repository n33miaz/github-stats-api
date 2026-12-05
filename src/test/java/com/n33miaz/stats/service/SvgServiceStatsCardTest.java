package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.n33miaz.stats.service.GithubService.Rank;
import com.n33miaz.stats.service.GithubService.StatsData;

class SvgServiceStatsCardTest {

    private final SvgService svgService = new SvgService(java.time.Clock.systemDefaultZone());

    private static String valueFor(String svg, String label) {
        Matcher m = Pattern.compile(
                Pattern.quote(label) + ":</text>\\s*<text[^>]*class=\"stat-value\">([^<]*)</text>").matcher(svg);
        assertTrue(m.find(), "row not found: " + label + System.lineSeparator() + svg);
        return m.group(1);
    }

    @Test
    void showsYearlyTotalAndContributedToOnSeparateLines() {
        StatsData stats = new StatsData(321, 845, 7, 12, 3, new Rank("B", 40.0));

        String svg = svgService.generateStatsCard(stats, Map.of(), false, null);

        assertEquals("845", valueFor(svg, "Total Contributions"));
        assertEquals("7", valueFor(svg, "Contributed to"));
    }
}
