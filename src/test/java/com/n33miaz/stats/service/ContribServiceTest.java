package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.service.ContribService.Animation;
import com.n33miaz.stats.service.ContribService.Metric;

class ContribServiceTest {

    /** A Saturday, so the last week is complete. */
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 11, 28);
    private static final List<String> LEVELS = List.of("000000", "111111", "222222", "333333", "444444");

    private final ContribService service = new ContribService();

    private static ContribService.Options options(Animation animation, Metric metric) {
        return new ContribService.Options(animation, metric, 11, 3, animation.defaultSeconds, LEVELS, "0d1117",
                "8b949e", "30363d", "f78166", false, false, 4, 7);
    }

    /** Calendar of {@code days} days ending on {@code last}, split into Sunday-based weeks. */
    private static GithubContributionResponse calendar(LocalDate last, int days, IntUnaryOperator countOfDay) {
        List<GithubContributionResponse.Week> weeks = new ArrayList<>();
        List<GithubContributionResponse.ContributionDay> current = new ArrayList<>();
        LocalDate first = last.minusDays(days - 1L);
        for (int i = 0; i < days; i++) {
            LocalDate day = first.plusDays(i);
            if (day.getDayOfWeek().getValue() == 7 && !current.isEmpty()) {
                weeks.add(new GithubContributionResponse.Week(current));
                current = new ArrayList<>();
            }
            current.add(new GithubContributionResponse.ContributionDay(day.toString(), countOfDay.applyAsInt(i),
                    "#ebedf0"));
        }
        weeks.add(new GithubContributionResponse.Week(current));
        return new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(weeks)))));
    }

    private static WakaTimeSummaryResponse waka(LocalDate last, double... seconds) {
        List<WakaTimeSummaryResponse.Summary> data = new ArrayList<>();
        for (int i = 0; i < seconds.length; i++) {
            LocalDate day = last.minusDays(seconds.length - 1L - i);
            data.add(new WakaTimeSummaryResponse.Summary(
                    new WakaTimeSummaryResponse.GrandTotal(seconds[i], "text"),
                    new WakaTimeSummaryResponse.Range(day.toString())));
        }
        return new WakaTimeSummaryResponse(data);
    }

    private static Document parse(String svg) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    }

    /** Day cells: the rects inside the grid group, without the snake head. */
    private static List<Element> cells(Document d) {
        Element grid = (Element) d.getElementsByTagName("g").item(0);
        List<Element> cells = new ArrayList<>();
        NodeList children = grid.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element e && e.getTagName().equals("rect")
                    && e.getElementsByTagName("animateMotion").getLength() == 0) {
                cells.add(e);
            }
        }
        return cells;
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    @Test
    void gridHas53WeeksOfSevenDaysWithLevelColours() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 400, i -> i % 5), null, LAST_DAY,
                options(Animation.NONE, Metric.CONTRIBUTIONS));
        List<Element> cells = cells(parse(svg));

        assertEquals(53 * 7, cells.size());
        LocalDate first = LAST_DAY.minusDays(53 * 7 - 1);
        for (int k = 0; k < cells.size(); k++) {
            int dayIndex = 400 - 53 * 7 + k;
            assertEquals("#" + LEVELS.get(dayIndex % 5), cells.get(k).getAttribute("fill"), "cell " + k);
        }
        Element firstCell = cells.get(0);
        assertEquals("0", firstCell.getAttribute("x"));
        assertEquals(String.valueOf(first.getDayOfWeek().getValue() % 7 * 14), firstCell.getAttribute("y"));
        assertEquals("728", cells.get(cells.size() - 1).getAttribute("x"));
    }

    @Test
    void partialLastWeekStopsAtLastDay() throws Exception {
        LocalDate wednesday = LAST_DAY.minusDays(3);
        String svg = service.render(calendar(wednesday, 371, i -> 1), null, wednesday,
                options(Animation.NONE, Metric.CONTRIBUTIONS));
        List<Element> cells = cells(parse(svg));
        assertEquals(52 * 7 + 4, cells.size());
        assertEquals("42", cells.get(cells.size() - 1).getAttribute("y"));
    }

    @Test
    void levelsScaleToTheBusiestDay() {
        assertEquals(0, ContribService.level(0, 10));
        assertEquals(1, ContribService.level(1, 10));
        assertEquals(2, ContribService.level(5, 10));
        assertEquals(3, ContribService.level(7, 10));
        assertEquals(4, ContribService.level(10, 10));
        assertEquals(0, ContribService.level(3, 0));
    }

    @Test
    void snakeWalksDownEvenColumnsAndUpOddOnes() {
        assertEquals(0, ContribService.snakeIndex(0, 0));
        assertEquals(6, ContribService.snakeIndex(0, 6));
        assertEquals(7, ContribService.snakeIndex(1, 6));
        assertEquals(13, ContribService.snakeIndex(1, 0));
        assertEquals(14, ContribService.snakeIndex(2, 0));
        String path = ContribService.snakePath(14, 5.5);
        assertTrue(path.startsWith("M5.5 5.5V89.5H19.5V5.5H33.5"), path);
        assertEquals(53, count(path, "V"));
    }

    @Test
    void snakeEatsEveryCellWithContributions() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> i % 3 == 0 ? 2 : 0), null, LAST_DAY,
                options(Animation.SNAKE, Metric.CONTRIBUTIONS));
        Document d = parse(svg);

        assertEquals(1, d.getElementsByTagName("animateMotion").getLength());
        NodeList animates = d.getElementsByTagName("animate");
        int eaten = 0;
        double previous = -1;
        for (int i = 0; i < animates.getLength(); i++) {
            Element a = (Element) animates.item(i);
            if (a.getAttribute("attributeName").equals("stroke-dashoffset")) {
                continue;
            }
            assertEquals("fill", a.getAttribute("attributeName"));
            assertEquals("discrete", a.getAttribute("calcMode"));
            assertEquals("indefinite", a.getAttribute("repeatCount"));
            String[] keyTimes = a.getAttribute("keyTimes").split(";");
            assertEquals(a.getAttribute("values").split(";").length, keyTimes.length);
            assertEquals("#000000", a.getAttribute("values").split(";")[1]);
            double t = Double.parseDouble(keyTimes[1]);
            assertTrue(t > 0 && t <= ContribService.SNAKE_MOVE_SHARE, "keyTime " + t);
            if (((Element) a.getParentNode()).getAttribute("x").equals("0")) {
                assertTrue(t > previous, "eaten in path order");
                previous = t;
            }
            eaten++;
        }
        assertEquals(124, eaten);
        assertTrue(svg.contains("stroke-dasharray"));
        assertFalse(svg.contains("<script"));
    }

    @Test
    void waveDelaysEveryCellByColumn() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> 1), null, LAST_DAY,
                options(Animation.WAVE, Metric.CONTRIBUTIONS));
        parse(svg);
        assertTrue(svg.contains("@keyframes w"));
        assertEquals(371, count(svg, "animation-delay:"));
        assertEquals(0, count(svg, "<animate"));
        assertTrue(svg.contains("animation-delay:3.92s"), "last column starts last");
    }

    @Test
    void fillMakesCellsAppearInSequence() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> 0), null, LAST_DAY,
                options(Animation.FILL, Metric.CONTRIBUTIONS));
        List<Element> cells = cells(parse(svg));
        assertTrue(svg.contains("@keyframes f"));
        assertEquals("animation-delay:0.00s", cells.get(0).getAttribute("style"));
        assertEquals("animation-delay:0.01s", cells.get(1).getAttribute("style"));
        assertEquals("animation-delay:2.99s", cells.get(cells.size() - 1).getAttribute("style"));
    }

    @Test
    void pulseAnimatesOnlyCellsWithContributions() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> i % 2), null, LAST_DAY,
                options(Animation.PULSE, Metric.CONTRIBUTIONS));
        parse(svg);
        assertTrue(svg.contains("@keyframes p"));
        assertEquals(185, count(svg, "class=\"a\""));
    }

    @Test
    void noneIsStatic() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> 3), null, LAST_DAY,
                options(Animation.NONE, Metric.CONTRIBUTIONS));
        parse(svg);
        assertFalse(svg.contains("<animate"));
        assertFalse(svg.contains("@keyframes"));
        assertFalse(svg.contains("animation"));
        assertTrue(svg.contains(">1113 contributions in the last year<"));
    }

    @Test
    void timeMetricColoursCellsByCodedSeconds() throws Exception {
        WakaTimeSummaryResponse time = waka(LAST_DAY, 0, 3600, 7200, 0, 10800, 14400, 1800);
        String svg = service.render(null, time, LAST_DAY, options(Animation.NONE, Metric.TIME));
        List<Element> cells = cells(parse(svg));

        assertEquals(371, cells.size());
        List<String> lastWeek = cells.subList(364, 371).stream().map(e -> e.getAttribute("fill")).toList();
        assertEquals(List.of("#000000", "#111111", "#222222", "#000000", "#333333", "#444444", "#111111"), lastWeek);
        assertTrue(cells.subList(0, 364).stream().allMatch(e -> e.getAttribute("fill").equals("#000000")));
        assertTrue(svg.contains(">10h 30m coded in the last 7 days<"), svg);
    }

    @Test
    void bothKeepsContributionsInGridAndTimeInCaption() throws Exception {
        String svg = service.render(calendar(LAST_DAY, 371, i -> i == 370 ? 4 : 0), waka(LAST_DAY, 5400), LAST_DAY,
                options(Animation.NONE, Metric.BOTH));
        List<Element> cells = cells(parse(svg));
        assertEquals("#444444", cells.get(370).getAttribute("fill"));
        assertTrue(svg.contains(">4 contributions in the last year &#183; 1h 30m coded in the last 7 days<"), svg);
    }

    @ParameterizedTest
    @EnumSource(value = Metric.class, names = { "TIME", "BOTH" })
    void ignoresCodedDatesOutsideRequestedWindow(Metric metric) throws Exception {
        WakaTimeSummaryResponse time = waka(LAST_DAY.plusDays(1), 14400, 1800, 0, 0, 0, 0, 0, 0, 3600, 7200);
        String svg = service.render(calendar(LAST_DAY, 371, i -> 0), time, LAST_DAY,
                options(Animation.NONE, metric));
        List<Element> grid = cells(parse(svg));

        assertAll(
                () -> assertTrue(svg.contains("1h 30m coded in the last 7 days")),
                () -> {
                    if (metric == Metric.TIME) {
                        assertEquals("#000000", grid.get(362).getAttribute("fill"), "day before the window");
                        assertEquals("#222222", grid.get(363).getAttribute("fill"), "first day of the window");
                        assertEquals("#444444", grid.get(370).getAttribute("fill"), "last day of the window");
                    }
                });
    }

    @Test
    void compactCombinedCaptionFitsInsideCard() throws Exception {
        ContribService.Options compact = new ContribService.Options(Animation.NONE, Metric.BOTH, 4, 0, 0,
                LEVELS, "0d1117", "8b949e", "30363d", "f78166", false, false, 4, 7);
        Document svg = parse(service.render(calendar(LAST_DAY, 371, i -> 3), waka(LAST_DAY, 5400),
                LAST_DAY, compact));
        NodeList captions = svg.getElementsByTagName("text");
        int width = Integer.parseInt(svg.getDocumentElement().getAttribute("width"));
        int height = Integer.parseInt(svg.getDocumentElement().getAttribute("height"));
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        FontRenderContext context = new FontRenderContext(null, true, true);

        assertEquals(232, width);
        for (int i = 0; i < captions.getLength(); i++) {
            Element line = (Element) captions.item(i);
            double right = Integer.parseInt(line.getAttribute("x"))
                    + font.getStringBounds(line.getTextContent(), context).getWidth();
            assertTrue(right <= width - 10, () -> "Caption exceeds the right padding: " + right);
        }
        assertEquals(2, captions.getLength());
        Element contributions = (Element) captions.item(0);
        Element time = (Element) captions.item(1);
        assertEquals("1113 contributions in the last year", contributions.getTextContent());
        assertEquals("1h 30m coded in the last 7 days", time.getTextContent());
        int firstBaseline = Integer.parseInt(contributions.getAttribute("y"));
        int secondBaseline = Integer.parseInt(time.getAttribute("y"));
        assertTrue(secondBaseline - firstBaseline >= font.getSize());
        assertTrue(secondBaseline < height);

        ContribService.Options hideCaption = new ContribService.Options(Animation.NONE, Metric.BOTH, 4, 0, 0,
                LEVELS, "0d1117", "8b949e", "30363d", "f78166", false, true, 4, 7);
        Document hidden = parse(service.render(calendar(LAST_DAY, 371, i -> 3), waka(LAST_DAY, 5400),
                LAST_DAY, hideCaption));
        assertEquals(0, hidden.getElementsByTagName("text").getLength());
        assertEquals("48", hidden.getDocumentElement().getAttribute("height"));
    }

    @ParameterizedTest
    @EnumSource(Animation.class)
    void fullYearStaysUnderDocumentedSize(Animation animation) throws Exception {
        GithubContributionResponse busy = calendar(LAST_DAY, 371, i -> 1 + i * 37 % 50);
        ContribService.Options large = new ContribService.Options(animation, Metric.BOTH, 24, 8,
                animation.defaultSeconds, LEVELS, "0d1117", "8b949e", "30363d", "f78166", false, false, 20, 90);
        for (ContribService.Options o : List.of(options(animation, Metric.BOTH), large)) {
            String svg = service.render(busy, waka(LAST_DAY, 3600, 7200), LAST_DAY, o);
            parse(svg);
            int bytes = svg.getBytes(StandardCharsets.UTF_8).length;
            assertTrue(bytes < ContribService.MAX_BYTES, animation + " is " + bytes + " bytes");
        }
    }
}
