package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class SvgTextTest {

    @Test
    void escapesXmlSpecialCharacters() {
        assertEquals("&amp;&lt;&gt;&quot;&apos;", SvgText.escapeHtml("&<>\"'"));
        assertEquals("", SvgText.escapeHtml(null));
    }

    @Test
    void truncatesWithEllipsis() {
        assertEquals("abc...", SvgText.truncate("abcdef", 3));
        assertEquals("abc", SvgText.truncate("abc", 3));
        assertEquals("", SvgText.truncate(null, 3));
    }

    @Test
    void formatsThousandsAndDurations() {
        assertEquals("999", SvgText.kFormatter(999));
        assertEquals(String.format("%.1fk", 1.5), SvgText.kFormatter(1500));
        assertEquals("0m", SvgText.formatDurationShort(0));
        assertEquals("2h", SvgText.formatDurationShort(7200));
        assertEquals("1h 05m", SvgText.formatDurationFull(3900));
    }

    @Test
    void formatsDatesAndTitles() {
        assertEquals("05/03", SvgText.formatDateDDMM("2026-03-05"));
        assertEquals("bad", SvgText.formatDateDDMM("bad"));
        assertEquals("Hello", SvgText.capitalizeTitle("hello"));
        assertEquals("", SvgText.capitalizeTitle(null));
    }

    @Test
    void wrapsAndMeasuresText() {
        assertEquals(List.of("aaa bbb"), SvgText.wrapText("aaa bbb", 20, 2));
        assertEquals(9 + 4 + 4, SvgText.estimateTextWidth("A i"));
        assertEquals(0, SvgText.estimateTextWidth(null));
    }
}
