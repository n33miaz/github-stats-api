package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.InputSource;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.GithubContributionResponse.ContributionDay;
import com.n33miaz.stats.service.RhythmService.Animation;
import com.n33miaz.stats.service.RhythmService.Layout;

class RhythmServiceTest {

    /** A Saturday. */
    private static final LocalDate END = LocalDate.of(2026, 11, 28);
    private static final Path SNAPSHOTS = Path.of("src/test/resources/snapshots/cards");

    private final RhythmService service = new RhythmService();

    private static RhythmService.Options options(Layout layout, Animation animation, DayOfWeek weekStart,
            String title) {
        return new RhythmService.Options(layout, animation, 2, weekStart, title, "0d1117", "58a6ff", "8b949e",
                "2ea043", "58a6ff", "30363d", true);
    }

    private static RhythmService.Options draw(Layout layout) {
        return options(layout, Animation.DRAW, DayOfWeek.MONDAY, null);
    }

    private static GithubContributionResponse calendar(List<ContributionDay> days) {
        return new GithubContributionResponse(new GithubContributionResponse.Data(new GithubContributionResponse.User(
                new GithubContributionResponse.ContributionsCollection(new GithubContributionResponse.ContributionCalendar(
                        List.of(new GithubContributionResponse.Week(days)))))));
    }

    private static ContributionDay day(String date, int count) {
        return new ContributionDay(date, count, "#ebedf0");
    }

    /** A year that peaks on Wednesdays and slows down at the weekend. */
    private static GithubContributionResponse sample() {
        int[] typical = { 5, 7, 9, 6, 4, 1, 2 };
        List<ContributionDay> days = new ArrayList<>();
        for (LocalDate d = END.minusYears(1); !d.isAfter(END); d = d.plusDays(1)) {
            days.add(day(d.toString(), typical[d.getDayOfWeek().ordinal()] + d.getDayOfMonth() % 3));
        }
        return calendar(days);
    }

    private static void assertValidXml(String svg) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
    }

    /** Length of each day's shape beyond its base: petals from the inner ring, bars from the base line. */
    private static List<Double> lengths(String svg, Layout layout) {
        Pattern shape = Pattern.compile(layout == Layout.RADIAL ? "class=\"b\" d=\"M[^\"A]*A([\\d.]+) ()"
                : "class=\"b\" d=\"M[\\d.]+ ([\\d.]+)V([\\d.]+)");
        List<Double> lengths = new ArrayList<>();
        for (Matcher m = shape.matcher(svg); m.find();) {
            double first = Double.parseDouble(m.group(1));
            double length = layout == Layout.RADIAL ? first - RhythmService.INNER_RADIUS
                    : first - Double.parseDouble(m.group(2));
            lengths.add(Math.round(length * 10) / 10.0);
        }
        return lengths;
    }

    private static List<String> dayLabels(String svg) {
        List<String> labels = new ArrayList<>();
        for (Matcher m = Pattern.compile(">(Mon|Tue|Wed|Thu|Fri|Sat|Sun)<").matcher(svg); m.find();) {
            labels.add(m.group(1));
        }
        return labels;
    }

    @Test
    void summaryAddsUpEachWeekdayUntilTheLastDay() {
        Map<LocalDate, Double> days = new HashMap<>();
        days.put(LocalDate.of(2026, 11, 16), 2.0);
        days.put(LocalDate.of(2026, 11, 23), 3.0);
        days.put(LocalDate.of(2026, 11, 25), 4.0);
        days.put(LocalDate.of(2026, 11, 26), -8.0);
        days.put(LocalDate.of(2026, 11, 28), 1.0);
        days.put(LocalDate.of(2026, 11, 29), 50.0);

        RhythmService.Summary s = RhythmService.summarize(days, END);

        assertThat(s.total()).isEqualTo(10);
        assertThat(s.count(DayOfWeek.MONDAY)).isEqualTo(5);
        assertThat(s.count(DayOfWeek.WEDNESDAY)).isEqualTo(4);
        assertThat(s.count(DayOfWeek.THURSDAY)).isZero();
        assertThat(s.count(DayOfWeek.SATURDAY)).isEqualTo(1);
        assertThat(s.count(DayOfWeek.SUNDAY)).isZero();
        assertThat(s.strongest()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(s.from()).isEqualTo("2026-11-16");
        assertThat(s.to()).isEqualTo("2026-11-28");
    }

    @Test
    void tiesGoToTheEarliestDayFromMonday() {
        Map<LocalDate, Double> days = Map.of(LocalDate.of(2026, 11, 22), 5.0, LocalDate.of(2026, 11, 27), 5.0);

        assertThat(RhythmService.summarize(days, END).strongest()).isEqualTo(DayOfWeek.FRIDAY);
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void sampleYearMatchesTheSnapshot(Layout layout) throws Exception {
        String svg = service.render(sample(), END, draw(layout));

        assertValidXml(svg);
        assertThat(lengths(svg, layout)).hasSize(7);
        assertThat(dayLabels(svg)).containsExactly("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
        assertThat(svg).contains(">Weekday rhythm<", ">Strongest day<", ">Wednesday<",
                ">Nov 28, 2025 - Nov 28, 2026<", "aria-label=\"Weekday rhythm: strongest day Wednesday, ");
        assertThat(svg.getBytes(StandardCharsets.UTF_8).length).isLessThan(RhythmService.MAX_BYTES);
        Path snapshot = SNAPSHOTS.resolve("rhythm-" + layout.name().toLowerCase() + ".svg");
        if (Boolean.getBoolean("snapshots.update")) {
            Files.writeString(snapshot, svg);
        }
        assertThat(svg).isEqualTo(Files.readString(snapshot));
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void everyDayShowsItsShareAndOnlyTheStrongestIsHighlighted(Layout layout) {
        String svg = service.render(calendar(List.of(day("2026-11-23", 1), day("2026-11-24", 5),
                day("2026-11-25", 2))), END, draw(layout));

        assertThat(svg).contains(">12.5%<", ">62.5%<", ">25%<", ">62.5% of contributions<", ">Tuesday<");
        assertThat(svg.split(">0%<", -1)).hasSize(5);
        List<Double> lengths = lengths(svg, layout);
        double max = lengths.get(1);
        assertThat(lengths.get(0)).isEqualTo(Math.round(max * 2) / 10.0);
        assertThat(lengths.subList(3, 7)).containsOnly(2.0);
        assertThat(svg.split("class=\"b\"[^>]*fill=\"#58a6ff\"", -1)).hasSize(2);
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void daysDrawThemselvesInTurnAndStandStillForReducedMotion(Layout layout) {
        String svg = service.render(sample(), END, draw(layout));

        List<Double> delays = new ArrayList<>();
        for (Matcher m = Pattern.compile("class=\"b\"[^>]*animation-delay:([\\d.]+)s").matcher(svg); m.find();) {
            delays.add(Double.parseDouble(m.group(1)));
        }
        assertThat(delays).hasSize(7).isSorted().doesNotHaveDuplicates().startsWith(0.0).endsWith(1.2);
        assertThat(svg).contains("animation:draw 0.80s",
                "@media (prefers-reduced-motion:reduce){.b,.c{animation:none}}")
                .doesNotContain("<script", "<animate", "href", "url(");
        // hidden states live only in the keyframes, so the picture is complete when they do not run
        assertThat(svg.replaceAll("@keyframes \\w+\\{(?:[^{}]*\\{[^}]*\\})*\\}", ""))
                .doesNotContain("dash", "fill-opacity", "opacity:0");
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void noAnimationDrawsTheSamePictureWithoutMotion(Layout layout) {
        String still = service.render(sample(), END, options(layout, Animation.NONE, DayOfWeek.MONDAY, null));

        assertThat(still).doesNotContain("animation", "@keyframes", "pathLength");
        assertThat(lengths(still, layout)).hasSize(7)
                .isEqualTo(lengths(service.render(sample(), END, draw(layout)), layout));
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void theWeekCanStartOnSunday(Layout layout) {
        String svg = service.render(sample(), END, options(layout, Animation.DRAW, DayOfWeek.SUNDAY, null));

        assertThat(dayLabels(svg)).containsExactly("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat");
        assertThat(lengths(svg, layout).get(3)).isEqualTo(lengths(svg, layout).stream().max(Double::compare).get());
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void emptyCalendarsStillShowSevenMarks(Layout layout) throws Exception {
        for (GithubContributionResponse data : new GithubContributionResponse[] { null,
                new GithubContributionResponse(null), calendar(List.of()), calendar(List.of(day("2026-11-28", 0))) }) {
            String svg = service.render(data, END, draw(layout));

            assertValidXml(svg);
            assertThat(lengths(svg, layout)).hasSize(7).containsOnly(2.0);
            assertThat(svg).contains(">-<", ">0<", "aria-label=\"Weekday rhythm: no contributions\"")
                    .doesNotContain("NaN", "Infinity", "null");
        }
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void singleDayTakesTheWholeShare(Layout layout) throws Exception {
        String svg = service.render(calendar(List.of(day("2026-11-28", 1), day("not a date", 9))), END, draw(layout));

        assertValidXml(svg);
        assertThat(svg).contains(">Saturday<", ">100%<", ">contribution<", ">Nov 28, 2026<")
                .doesNotContain("Nov 28, 2026 -");
        assertThat(lengths(svg, layout)).filteredOn(l -> l > 2).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void veryLargeCountsStayShortAndDoNotOverflow(Layout layout) throws Exception {
        List<ContributionDay> days = new ArrayList<>();
        for (LocalDate d = END.minusDays(363); !d.isAfter(END); d = d.plusDays(1)) {
            days.add(day(d.toString(), Integer.MAX_VALUE));
        }
        String svg = service.render(calendar(days), END, draw(layout));

        assertValidXml(svg);
        assertThat(svg).contains(">781.7B<", ">111.7B<", ">14.3%<").doesNotContain(">-");
        assertThat(lengths(svg, layout)).hasSize(7).allMatch(l -> l > 50 && l <= 84);
    }

    @ParameterizedTest
    @CsvSource({ "0,0,0%", "0,9,0%", "9,9,100%", "1,8,12.5%", "1,4,25%", "1,3,33.3%", "1,100000,<0.1%",
            "99999,100000,>99.9%", "1,1000,0.1%" })
    void shares(long count, long total, String expected) {
        assertThat(RhythmService.share(count, total)).isEqualTo(expected);
    }

    @Test
    void tinySharesAreEscaped() throws Exception {
        for (Layout layout : Layout.values()) {
            String svg = service.render(calendar(List.of(day("2026-11-23", 1), day("2026-11-24", 1_000_000))), END,
                    draw(layout));

            assertValidXml(svg);
            assertThat(svg).contains("&lt;0.1%", "&gt;99.9%");
        }
    }

    @ParameterizedTest
    @EnumSource(Layout.class)
    void onlyDaysAreMentioned(Layout layout) {
        assertThat(service.render(sample(), END, draw(layout))).doesNotContainIgnoringCase("hour")
                .doesNotContainIgnoringCase("clock").doesNotContainPattern("\\d:\\d\\d|\\d ?[ap]m\\b");
    }

    @ParameterizedTest
    @ValueSource(strings = { "</text><script>alert(1)</script>", "\" onload=\"x", "a & b %s %d", "\uD83D\u0000\uFFFF",
            "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80"
                    + "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80" })
    void hostileTitlesStayText(String title) throws Exception {
        for (Layout layout : Layout.values()) {
            String svg = service.render(sample(), END, options(layout, Animation.DRAW, DayOfWeek.MONDAY, title));

            assertValidXml(svg);
            assertThat(svg).doesNotContain("<script", "\" onload");
        }
    }

    @Test
    void longTitlesAreShortened() {
        String svg = service.render(sample(), END,
                options(Layout.BARS, Animation.DRAW, DayOfWeek.MONDAY, "x".repeat(5000)));

        assertThat(svg).contains("x...<").doesNotContain("x".repeat(40));
    }
}
