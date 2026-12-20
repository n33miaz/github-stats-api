package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StatsControllerGraphDaysTest {

    @Test
    void acceptsSupportedWindows() {
        assertEquals(7, StatsController.resolveGraphDays("7"));
        assertEquals(30, StatsController.resolveGraphDays("30"));
        assertEquals(90, StatsController.resolveGraphDays("90"));
    }

    @Test
    void missingValueDefaultsToSeven() {
        assertEquals(7, StatsController.resolveGraphDays(null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "-5", "15", "365", "abc", "", "7.5", "30days" })
    void invalidValueFallsBackToSeven(String raw) {
        assertEquals(7, StatsController.resolveGraphDays(raw));
    }
}
