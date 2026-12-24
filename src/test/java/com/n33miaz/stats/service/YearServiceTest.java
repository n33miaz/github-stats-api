package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.InputSource;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.GithubContributionResponse.ContributionDay;

class YearServiceTest {

    private static final LocalDate END = LocalDate.of(2026, 11, 28);
    private static final Path SNAPSHOT = Path.of("src/test/resources/snapshots/cards/year-default.svg");

    private final YearService service = new YearService();

    private static YearService.Options options(YearService.Animation animation, String title) {
        return new YearService.Options(animation, 2, title, "0d1117", "58a6ff", "8b949e", "2ea043", "58a6ff",
                "30363d", true);
    }

    private static final YearService.Options GROW = options(YearService.Animation.GROW, null);

    private static GithubContributionResponse calendar(List<ContributionDay> days) {
        return new GithubContributionResponse(new GithubContributionResponse.Data(new GithubContributionResponse.User(
                new GithubContributionResponse.ContributionsCollection(new GithubContributionResponse.ContributionCalendar(
                        List.of(new GithubContributionResponse.Week(days)))))));
    }

    private static ContributionDay day(String date, int count) {
        return new ContributionDay(date, count, "#ebedf0");
    }

    /** A year with quiet weekends and a busy spring. */
    private static GithubContributionResponse sample() {
        List<ContributionDay> days = new ArrayList<>();
        for (LocalDate d = END.minusYears(1); !d.isAfter(END); d = d.plusDays(1)) {
            int busy = 9 - Math.abs(d.getMonthValue() - 5);
            boolean weekend = d.getDayOfWeek().getValue() > 5;
            int count = weekend && d.getMonthValue() != 5 ? 0 : busy + d.getDayOfMonth() % 4
                    + (d.getDayOfWeek() == DayOfWeek.WEDNESDAY ? 3 : 0);
            days.add(day(d.toString(), Math.max(0, count)));
        }
        return calendar(days);
    }

    private static void assertValidXml(String svg) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
    }

    private static List<Double> barHeights(String svg) {
        Matcher m = Pattern.compile("<rect class=\"b\"[^>]* height=\"([\\d.]+)\"").matcher(svg);
        List<Double> heights = new ArrayList<>();
        while (m.find()) {
            heights.add(Double.parseDouble(m.group(1)));
        }
        return heights;
    }

    @Test
    void summaryCountsOnlyTheTwelveMonthsUpToTheLastDay() {
        Map<LocalDate, Double> days = new HashMap<>();
        days.put(LocalDate.of(2025, 11, 30), 50.0);
        days.put(LocalDate.of(2025, 12, 1), 2.0);
        days.put(LocalDate.of(2026, 3, 30), 4.0);
        days.put(LocalDate.of(2026, 3, 31), 1.0);
        days.put(LocalDate.of(2026, 4, 1), 3.0);
        days.put(LocalDate.of(2026, 11, 28), 1.0);
        days.put(LocalDate.of(2026, 11, 29), 50.0);

        YearService.Summary s = YearService.summarize(days, END);

        assertThat(s.total()).isEqualTo(11);
        assertThat(s.months()).hasSize(12);
        assertThat(s.months().getFirst()).isEqualTo(new YearService.MonthTotal(YearMonth.of(2025, 12), 2));
        assertThat(s.months().getLast()).isEqualTo(new YearService.MonthTotal(YearMonth.of(2026, 11), 1));
        assertThat(s.bestMonth()).isEqualTo(new YearService.MonthTotal(YearMonth.of(2026, 3), 5));
        assertThat(s.bestWeekday()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(s.bestWeekdayCount()).isEqualTo(6);
        assertThat(s.streak()).isEqualTo(3);
        assertThat(s.streakStart()).isEqualTo("2026-03-30");
        assertThat(s.streakEnd()).isEqualTo("2026-04-01");
    }

    @Test
    void tiesGoToTheEarliest() {
        Map<LocalDate, Double> days = Map.of(LocalDate.of(2026, 2, 3), 5.0, LocalDate.of(2026, 6, 1), 5.0);

        YearService.Summary s = YearService.summarize(days, END);

        assertThat(s.bestMonth().month()).isEqualTo(YearMonth.of(2026, 2));
        assertThat(s.bestWeekday()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(s.streakStart()).isEqualTo("2026-02-03");
    }

    @Test
    void sampleYearMatchesTheSnapshot() throws Exception {
        String svg = service.render(sample(), END, GROW);

        assertValidXml(svg);
        assertThat(barHeights(svg)).hasSize(12);
        assertThat(svg).contains(">May 2026<", ">Wednesday<", ">Dec 2025 - Nov 2026<", ">Year in review<");
        assertThat(svg.getBytes(StandardCharsets.UTF_8).length).isLessThan(YearService.MAX_BYTES);
        if (Boolean.getBoolean("snapshots.update")) {
            Files.writeString(SNAPSHOT, svg);
        }
        assertThat(svg).isEqualTo(Files.readString(SNAPSHOT));
    }

    @Test
    void barsGrowInTurnAndStandStillForReducedMotion() {
        String svg = service.render(sample(), END, GROW);

        Matcher m = Pattern.compile("<rect class=\"b\"[^>]*animation-delay:([\\d.]+)s").matcher(svg);
        List<Double> delays = new ArrayList<>();
        while (m.find()) {
            delays.add(Double.parseDouble(m.group(1)));
        }
        assertThat(delays).hasSize(12).isSorted().doesNotHaveDuplicates().startsWith(0.0).endsWith(1.5);
        assertThat(svg).contains("@media (prefers-reduced-motion:reduce){.b,.c{animation:none}}")
                .doesNotContain("<script", "<animate", "href");
    }

    @Test
    void noAnimationDrawsTheSameBarsWithoutMotion() {
        String still = service.render(sample(), END, options(YearService.Animation.NONE, null));

        assertThat(still).doesNotContain("animation", "@keyframes");
        assertThat(barHeights(still)).isEqualTo(barHeights(service.render(sample(), END, GROW)));
    }

    @Test
    void emptyCalendarsStillShowTwelveMarks() throws Exception {
        for (GithubContributionResponse data : new GithubContributionResponse[] { null,
                new GithubContributionResponse(null), calendar(List.of()), calendar(List.of(day("2026-11-28", 0))) }) {
            String svg = service.render(data, END, GROW);

            assertValidXml(svg);
            assertThat(barHeights(svg)).hasSize(12).containsOnly(2.0);
            assertThat(svg).contains(">0 days<", ">-<").doesNotContain("NaN", "Infinity", "null");
        }
    }

    @Test
    void singleDayUsesSingularWords() throws Exception {
        String svg = service.render(calendar(List.of(day("2026-11-28", 1), day("not a date", 9))), END, GROW);

        assertValidXml(svg);
        assertThat(svg).contains(">contribution<", ">1 contribution<", ">1 day<", ">Nov 28<", ">Saturday<")
                .doesNotContain("1 contributions");
        assertThat(barHeights(svg)).filteredOn(h -> h > 2).containsExactly(84.0);
    }

    @Test
    void veryLargeCountsStayShortAndDoNotOverflow() throws Exception {
        List<ContributionDay> days = new ArrayList<>();
        for (LocalDate d = END.minusYears(1); !d.isAfter(END); d = d.plusDays(1)) {
            days.add(day(d.toString(), Integer.MAX_VALUE));
        }
        String svg = service.render(calendar(days), END, GROW);

        assertValidXml(svg);
        assertThat(svg).contains(">779.5B<", ">363 days<").doesNotContain(">-");
        assertThat(barHeights(svg)).allMatch(h -> h <= 84);
    }

    @ParameterizedTest
    @CsvSource({ "0,0", "999,999", "1000,1k", "1249,1.2k", "999949,999.9k", "999950,1M", "1500000000,1.5B" })
    void compactNumbers(long value, String expected) {
        assertThat(YearService.compact(value)).isEqualTo(expected);
    }

    @Test
    void numbersKeepEveryDigitBelowAMillion() {
        assertThat(YearService.number(999_999)).isEqualTo("999,999");
        assertThat(YearService.number(1_000_000)).isEqualTo("1M");
    }

    @ParameterizedTest
    @ValueSource(strings = { "</text><script>alert(1)</script>", "\" onload=\"x", "a & b %s %d", "\uD83D\u0000\uFFFF",
            "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80"
                    + "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80" })
    void hostileTitlesStayText(String title) throws Exception {
        String svg = service.render(sample(), END, options(YearService.Animation.GROW, title));

        assertValidXml(svg);
        assertThat(svg).doesNotContain("<script", "\" onload");
    }

    @Test
    void longTitlesAreShortened() {
        String svg = service.render(sample(), END, options(YearService.Animation.GROW, "x".repeat(5000)));

        assertThat(svg).contains("x...<").doesNotContain("x".repeat(40));
    }
}
