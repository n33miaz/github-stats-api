package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.n33miaz.stats.dto.WakaTimeSummaryResponse;

class SvgServiceGraphDaysTest {

    private static final Pattern X_LABEL = Pattern.compile("class='axis-text'>\\d{2}/\\d{2}</text>");

    private static final Pattern HIT_AREA = Pattern.compile("r=\"([0-9.]+)\" fill=\"transparent\"");

    private final SvgService svg = new SvgService(
            Clock.fixed(Instant.parse("2026-03-15T15:00:00Z"), ZoneId.of("America/Sao_Paulo")));
    private final WakaTimeSummaryResponse emptyWaka = new WakaTimeSummaryResponse(Collections.emptyList());

    private int countXLabels(int days) {
        String out = svg.generateContributionGraph(null, emptyWaka, new HashMap<>(), false, "demo", days);
        Matcher m = X_LABEL.matcher(out);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    @ParameterizedTest
    @ValueSource(ints = { 7, 30, 90 })
    void eachWindowHasOnePointPerDay(int days) {
        assertEquals(days, svg.mergeData(null, emptyWaka, days, LocalDate.of(2026, 3, 15)).size());
    }

    @ParameterizedTest
    @CsvSource({ "7,7", "30,15", "90,15" })
    void axisLabelsStayReadable(int days, int maxLabels) {
        int labels = countXLabels(days);
        assertTrue(labels > 1 && labels <= maxLabels, "labels=" + labels);
    }

    @Test
    void everyDayLabelledForOneWeek() {
        assertEquals(7, countXLabels(7));
    }

    @Test
    void lastDayIsAlwaysLabelled() {
        String out = svg.generateContributionGraph(null, emptyWaka, new HashMap<>(), false, "demo", 90);
        assertTrue(out.contains("class='axis-text'>15/03</text>"));
    }

    @Test
    void titleReflectsWindow() {
        String week = svg.generateContributionGraph(null, emptyWaka, new HashMap<>(), false, "demo", 7);
        String quarter = svg.generateContributionGraph(null, emptyWaka, new HashMap<>(), false, "demo", 90);
        assertTrue(week.contains("Weekly Activity"));
        assertTrue(quarter.contains("Last 90 Days Activity"));
    }

    @ParameterizedTest
    @CsvSource({ "7,15.0", "30,11.72", "90,3.82" })
    void hoverAreasDoNotReachNeighbouringPoints(int days, double radius) {
        String out = svg.generateContributionGraph(null, emptyWaka, new HashMap<>(), false, "demo", days);
        Matcher m = HIT_AREA.matcher(out);
        int areas = 0;
        while (m.find()) {
            assertEquals(radius, Double.parseDouble(m.group(1)), 0.01);
            areas++;
        }
        assertEquals(days, areas);
    }
}
