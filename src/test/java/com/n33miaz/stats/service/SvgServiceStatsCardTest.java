package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.test.util.ReflectionTestUtils;

import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.service.GithubService.Rank;
import com.n33miaz.stats.service.GithubService.StatsData;

class SvgServiceStatsCardTest {

    /** A row spans from the top of its icon to the bottom of the icon box. */
    private static final int ROW_TOP = -10;
    private static final int ROW_BOTTOM = 6;

    private final SvgService svgService = new SvgService(Clock.systemUTC());

    private static String valueFor(String svg, String label) {
        Matcher m = Pattern.compile(
                Pattern.quote(label) + ":</text>\\s*<text[^>]*class=\"stat-value\">([^<]*)</text>").matcher(svg);
        assertTrue(m.find(), "row not found: " + label + System.lineSeparator() + svg);
        return m.group(1);
    }

    private static Matcher find(String svg, String regex) {
        Matcher m = Pattern.compile(regex).matcher(svg);
        assertTrue(m.find(), "not found: " + regex + System.lineSeparator() + svg);
        return m;
    }

    private static double number(String svg, String regex) {
        return Double.parseDouble(find(svg, regex).group(1));
    }

    /** Absolute y of each row: the rows group offset plus the row offset. */
    private static List<Integer> rowYs(String svg) {
        int groupY = Integer.parseInt(find(svg, "<!-- Stats -->\\s*<g transform=\"translate\\(25, (\\d+)\\)\">")
                .group(1));
        return Pattern.compile("<g transform=\"translate\\(0, (\\d+)\\)\">").matcher(svg).results()
                .map(r -> groupY + Integer.parseInt(r.group(1)))
                .toList();
    }

    private String card() {
        StatsData stats = new StatsData(321, 845, 7, 12, 3, new Rank("B", 40.0));
        return svgService.generateStatsCard(stats, Map.of(), false, "1,234 hrs 5 mins");
    }

    @Test
    @ResourceLock(Resources.LOCALE)
    void footnoteUsesAsciiCoordinatesUnderArabicLocale() {
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"));

            String svg = svgService.withFootnote("<svg width=\"450\" height=\"220\"></svg>",
                    "data from 2026-05-31", Map.of());

            assertTrue(svg.contains("class=\"data-age\" x=\"440\" y=\"214\""), svg);
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    @Test
    void showsYearlyTotalAndContributedToOnSeparateLines() {
        String svg = card();

        assertEquals("845", valueFor(svg, "Total Contributions"));
        assertEquals("7", valueFor(svg, "Contributed to"));
    }

    @Test
    void cardKeepsTheSharedSize() {
        String svg = card();

        assertTrue(svg.startsWith("<svg width=\"450\" height=\"220\" viewBox=\"0 0 450 220\""), svg);
    }

    @Test
    void statsAndStreakCardsHaveTheSameHeightSideBySide() {
        String streak = svgService.generateStreakCard(
                new StreakStatsDto(10, 3, "Jan 1 - Jan 3", 8, "Feb 1 - Feb 8"), Map.of(), false, null);

        String row = svgService.mergeSvgsHorizontal(List.of(
                new SvgService.SvgMergeItem(card(), null), new SvgService.SvgMergeItem(streak, null)), 5);

        assertTrue(row.startsWith("<svg width=\"905\" height=\"220\""), row);
        assertTrue(row.contains("<svg x=\"0\" y=\"0\" width=\"450\" height=\"220\""), row);
        assertTrue(row.contains("<svg x=\"455\" y=\"0\" width=\"450\" height=\"220\""), row);
    }

    @Test
    void badgeIsCentredBelowTheLastRow() {
        String svg = card();
        Matcher badge = find(svg, "<g transform=\"translate\\((\\d+), (\\d+)\\)\">\\s*<rect x=\"-60\"");
        List<Integer> rows = rowYs(svg);

        assertEquals(5, rows.size());
        assertEquals(450 / 2, Integer.parseInt(badge.group(1)));
        assertTrue(rows.get(4) + ROW_BOTTOM < Integer.parseInt(badge.group(2)), svg);
        assertTrue(Integer.parseInt(badge.group(2)) + 22 <= 220, svg);
    }

    @Test
    void ringIsCentredOnTheRowsAndSizedFromThem() {
        assertRing(card(), 0.3);
    }

    @Test
    void ringAndRowsFollowTheConfiguredLayout() {
        ReflectionTestUtils.setField(svgService, "statsRowSpacing", 25);
        ReflectionTestUtils.setField(svgService, "statsRingRatio", 0.25);

        String svg = card();
        List<Integer> rows = rowYs(svg);

        assertEquals(25, rows.get(1) - rows.get(0));
        assertRing(svg, 0.25);
    }

    @Test
    void oversizedLayoutSettingsStayInsideTheCard() {
        ReflectionTestUtils.setField(svgService, "statsRowSpacing", 500);
        ReflectionTestUtils.setField(svgService, "statsRingRatio", 5.0);

        String svg = card();

        assertTrue(rowYs(svg).get(4) + ROW_BOTTOM < 220 - 35, svg);
        // outer edge: radius plus half of the 6px stroke, inside the 100px column
        assertTrue(number(svg, "<circle [^>]*r=\"([0-9.]+)\"") + 3 <= 50, svg);
    }

    @Test
    void ringNumbersIgnoreTheDefaultLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("pt-BR"));

            String svg = card();

            find(svg, "stroke-dashoffset: [0-9]+\\.[0-9]+; \\}");
        } finally {
            Locale.setDefault(previous);
        }
    }

    private static void assertRing(String svg, double ratio) {
        List<Integer> rows = rowYs(svg);
        int top = rows.get(0) + ROW_TOP;
        int bottom = rows.get(4) + ROW_BOTTOM;
        Matcher circle = find(svg, "<circle cx=\"([0-9.]+)\" cy=\"([0-9.]+)\" r=\"([0-9.]+)\"[^>]*class=\"rank-circle\"");
        double cx = Double.parseDouble(circle.group(1));
        double cy = Double.parseDouble(circle.group(2));
        double r = Double.parseDouble(circle.group(3));
        Matcher text = find(svg, "<text x=\"([0-9.]+)\" y=\"([0-9.]+)\" class=\"rank-text\">");

        assertEquals((top + bottom) / 2.0, cy, 0.01);
        // middle of the 100px column that ends at the 25px right padding
        assertEquals(375, cx, 0.01);
        assertEquals((bottom - top) * ratio, r, 0.01);
        assertEquals(cx, Double.parseDouble(text.group(1)), 0.01);
        assertEquals(cy, Double.parseDouble(text.group(2)), 0.01);
        assertTrue(svg.contains("transform=\"rotate(-90 " + circle.group(1) + " " + circle.group(2) + ")\""), svg);
        assertEquals(2 * Math.PI * r, number(svg, "stroke-dasharray: ([0-9.]+);"), 0.1);
        // percentile 40 leaves 60% of the ring hidden at the end of the animation
        assertEquals(2 * Math.PI * r * 0.6, number(svg, "to \\{ stroke-dashoffset: ([0-9.]+);"), 0.1);
    }
}
