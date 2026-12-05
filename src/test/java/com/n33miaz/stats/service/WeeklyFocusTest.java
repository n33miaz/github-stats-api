package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.dto.WakaTimeStatsResponse.Data;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Item;
import com.n33miaz.stats.service.WeeklyFocus.Mode;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class WeeklyFocusTest {

    private static Data data(Item... items) {
        return new Data(List.of(items), List.of(), null);
    }

    private static Data markdownHeavy() {
        return data(
                new Item("Java", 40, "4 hrs"),
                new Item("Markdown", 50, "5 hrs"),
                new Item("Binary", 10, "1 hr"));
    }

    private static double percentOf(List<Item> items, String name) {
        return items.stream().filter(i -> i.name().equals(name)).findFirst().orElseThrow().percent();
    }

    private static double sum(List<Item> items) {
        return items.stream().mapToDouble(Item::percent).sum();
    }

    @Test
    void markdownKeepsOnlyItsRetainedShare() {
        List<Item> out = WeeklyFocus.compute(markdownHeavy(), Set.of(), Mode.TIME);

        // Markdown keeps 30% of 50 = 15; the other 45 goes to Java only.
        assertEquals(15.0, percentOf(out, "Markdown"), 1e-9);
        assertEquals(85.0, percentOf(out, "Java"), 1e-9);
        assertEquals(100.0, sum(out), 1e-9);
    }

    @Test
    void redistributionIsProportionalToTheLanguagesThatKeepTheirShare() {
        Data d = data(
                new Item("Java", 30, "3 hrs"),
                new Item("Python", 10, "1 hr"),
                new Item("Markdown", 40, "4 hrs"),
                new Item("Binary", 20, "2 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of(), Mode.TIME);

        // Markdown keeps 12; pool = 28 + 20 = 48 split 3:1 between Java and Python.
        assertEquals(12.0, percentOf(out, "Markdown"), 1e-9);
        assertEquals(66.0, percentOf(out, "Java"), 1e-9);
        assertEquals(22.0, percentOf(out, "Python"), 1e-9);
    }

    @Test
    void onlyPartialLanguagesShareThePoolWhenNothingElseIsLeft() {
        List<Item> out = WeeklyFocus.compute(
                data(new Item("Markdown", 60, "6 hrs"), new Item("Binary", 40, "4 hrs")), Set.of(), Mode.TIME);

        assertEquals(1, out.size());
        assertEquals(100.0, sum(out), 1e-9);
    }

    @Test
    void timeModeKeepsLanguagesSeparate() {
        Data d = data(new Item("HTML", 50, "5 hrs"), new Item("Java", 50, "5 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of(), Mode.TIME);

        assertEquals(50.0, percentOf(out, "HTML"), 1e-9);
        assertEquals(50.0, percentOf(out, "Java"), 1e-9);
    }

    @Test
    void groupedModeMergesScriptsWebAndDocs() {
        Data d = data(
                new Item("Shell", 5, "30 mins"),
                new Item("PowerShell", 5, "30 mins"),
                new Item("Batch", 5, "30 mins"),
                new Item("HTML", 5, "30 mins"),
                new Item("CSS", 5, "30 mins"),
                new Item("JavaScript", 5, "30 mins"),
                new Item("TypeScript", 5, "30 mins"),
                new Item("Java", 65, "6 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of(), Mode.GROUPED);

        assertEquals(3, out.size());
        assertEquals(65.0, percentOf(out, "Java"), 1e-9);
        assertEquals(20.0, percentOf(out, "Web"), 1e-9);
        assertEquals(15.0, percentOf(out, "Scripts"), 1e-9);
        assertEquals(100.0, sum(out), 1e-9);
    }

    @Test
    void groupedModeGroupsDocs() {
        Data d = data(
                new Item("JSON", 10, "1 hr"),
                new Item("YAML", 10, "1 hr"),
                new Item("Text", 10, "1 hr"),
                new Item("Java", 70, "7 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of(), Mode.GROUPED);

        assertEquals(30.0, percentOf(out, "Docs"), 1e-9);
        assertEquals(70.0, percentOf(out, "Java"), 1e-9);
    }

    @Test
    void codeModeFallsBackToTheTimeSplitWithoutWeeklyLanguageData() {
        assertEquals(
                WeeklyFocus.compute(markdownHeavy(), Set.of(), Mode.TIME),
                WeeklyFocus.compute(markdownHeavy(), Set.of(), Mode.CODE));
    }

    @Test
    void hybridModeAveragesTimeAndCodeShares() {
        assertEquals(
                WeeklyFocus.compute(markdownHeavy(), Set.of(), Mode.TIME),
                WeeklyFocus.compute(markdownHeavy(), Set.of(), Mode.HYBRID));
    }

    @Test
    void unknownOrMissingFocusFallsBackToTime() {
        assertEquals(Mode.TIME, Mode.DEFAULT);
        assertEquals(Mode.TIME, Mode.parse(null));
        assertEquals(Mode.TIME, Mode.parse(""));
        assertEquals(Mode.TIME, Mode.parse("nonsense"));
        assertEquals(Mode.TIME, Mode.parse("time"));
        assertEquals(Mode.CODE, Mode.parse("CODE"));
        assertEquals(Mode.HYBRID, Mode.parse(" hybrid "));
        assertEquals(Mode.GROUPED, Mode.parse("grouped"));
    }

    @Test
    void unknownOrMissingFocusUsesTheGivenFallback() {
        assertEquals(Mode.GROUPED, Mode.parse(null, Mode.GROUPED));
        assertEquals(Mode.GROUPED, Mode.parse("", Mode.GROUPED));
        assertEquals(Mode.GROUPED, Mode.parse("nonsense", Mode.GROUPED));
        assertEquals(Mode.TIME, Mode.parse("time", Mode.GROUPED));
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void sharesAlwaysSumToOneHundred(Mode mode) {
        Data d = data(
                new Item("Java", 33.3, "3 hrs"),
                new Item("Python", 21.1, "2 hrs"),
                new Item("Go", 14.7, "1 hr 20 mins"),
                new Item("Rust", 9.9, "50 mins"),
                new Item("Kotlin", 8.1, "40 mins"),
                new Item("Ruby", 5.5, "30 mins"),
                new Item("Dart", 3.3, "20 mins"),
                new Item("Markdown", 2.1, "10 mins"),
                new Item("Binary", 2.0, "9 mins"),
                new Item("PowerShell", 7.7, "45 mins"),
                new Item("JSON", 4.4, "25 mins"));
        List<Item> out = WeeklyFocus.compute(d, Set.of("PowerShell", "Markdown", "JSON"), mode);

        assertTrue(out.size() <= 6);
        assertEquals(100.0, sum(out), 1e-9);
    }

    private static String textOf(List<Item> items, String name) {
        return items.stream().filter(i -> i.name().equals(name)).findFirst().orElseThrow().text();
    }

    @Test
    void handedOverLanguagesGivePercentAndTimeInProportion() {
        Data d = data(
                new Item("Java", 30, "3 hrs"),
                new Item("Python", 10, "1 hr"),
                new Item("PowerShell", 20, "2 hrs"),
                new Item("Markdown", 30, "3 hrs"),
                new Item("JSON", 10, "1 hr"));
        List<Item> out = WeeklyFocus.compute(d, Set.of("PowerShell", "Markdown", "JSON"), Mode.TIME);

        // Markdown gives away everything, not only its noise share; the 6 hrs are split 3:1.
        assertEquals(List.of(
                new Item("Java", 75.0, "7 hrs 30 mins"),
                new Item("Python", 25.0, "2 hrs 30 mins")), out);
    }

    @Test
    void handedOverNamesIgnoreCaseAndApplyAliases() {
        Data d = data(
                new Item("Java", 50, "5 hrs"),
                new Item("TypeScript", 20, "2 hrs"),
                new Item("TSX", 10, "1 hr"),
                new Item("PowerShell", 20, "2 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of("tsx", "POWERSHELL"), Mode.TIME);

        assertEquals(List.of(new Item("Java", 100.0, "10 hrs")), out);
    }

    @Test
    void handedOverLanguagesStayOutOfTheirGroup() {
        Data d = data(
                new Item("Shell", 30, "3 hrs"),
                new Item("PowerShell", 40, "4 hrs"),
                new Item("Java", 30, "3 hrs"));
        List<Item> out = WeeklyFocus.compute(d, Set.of("PowerShell"), Mode.GROUPED);

        assertEquals(50.0, percentOf(out, "Scripts"), 1e-9);
        assertEquals("5 hrs", textOf(out, "Scripts"));
        assertEquals("5 hrs", textOf(out, "Java"));
    }

    @Test
    void nothingLeftToReceiveGivesAnEmptySplit() {
        Data d = data(new Item("PowerShell", 60, "6 hrs"), new Item("JSON", 40, "4 hrs"));

        assertTrue(WeeklyFocus.compute(d, Set.of("PowerShell", "JSON"), Mode.TIME).isEmpty());
    }

    @Test
    void namesAreSplitOnCommasWithoutBlanks() {
        assertEquals(Set.of("PowerShell", "Git Config"), WeeklyFocus.parseNames(" PowerShell , ,Git Config,"));
        assertTrue(WeeklyFocus.parseNames("").isEmpty());
        assertTrue(WeeklyFocus.parseNames(null).isEmpty());
    }

    @Test
    void emptyDataGivesAnEmptySplit() {
        assertTrue(WeeklyFocus.compute(null, Set.of(), Mode.TIME).isEmpty());
        assertTrue(WeeklyFocus.compute(data(), Set.of(), Mode.GROUPED).isEmpty());
    }
}
