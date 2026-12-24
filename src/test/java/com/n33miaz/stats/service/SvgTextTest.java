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

    @Test
    void escapeDropsCharactersIllegalInXml() {
        assertEquals("abcdefghi", SvgText.escapeHtml(
                "a\u0000b\u0008c\u000Bd\u001Fe\uFFFEf\uFFFFg\uD83Dh\uDE00i"));
    }

    @Test
    void escapeKeepsEveryLegalCharacter() {
        String legal = "\t\n\r ~\u00E9\u4E16\uD7FF\uE000\uFFFD\uD83D\uDE00";
        assertEquals(legal, SvgText.escapeHtml(legal));
    }

    @Test
    void truncateNeverSplitsASurrogatePair() {
        assertEquals("ab...", SvgText.truncate("ab\uD83D\uDE00cd", 3));
        assertEquals("ab\uD83D\uDE00...", SvgText.truncate("ab\uD83D\uDE00cd", 4));
        assertEquals("...", SvgText.truncate("\uD83D\uDE00cd", 1));
    }

    @Test
    void wrapEllipsisNeverSplitsASurrogatePair() {
        assertEquals(List.of("abcd..."), SvgText.wrapText("abcd\uD83D\uDE00xy tail", 10, 1));
        assertEquals(List.of("abc\uD83D\uDE00..."), SvgText.wrapText("abc\uD83D\uDE00xyz tail", 10, 1));
    }

    @Test
    void capitalizesTheFirstCodePoint() {
        assertEquals("\uD801\uDC00bc", SvgText.capitalizeTitle("\uD801\uDC28bc"));
        assertEquals("\uD83D\uDE00 song", SvgText.capitalizeTitle("\uD83D\uDE00 song"));
    }
}
