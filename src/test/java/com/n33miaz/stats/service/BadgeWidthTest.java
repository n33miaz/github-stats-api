package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class BadgeWidthTest {

    private static final String SOFT_HYPHEN = "\u00AD";
    private static final Pattern SVG_WIDTH = Pattern.compile("<svg width=\"(\\d+)\"");
    private static final Pattern RECT_WIDTH = Pattern.compile("<rect x=\"\\d+\" y=\"\\d+\" width=\"(\\d+)\"");

    private final SvgService svg = new SvgService(java.time.Clock.systemDefaultZone());

    private int standalone(String label) {
        Matcher m = SVG_WIDTH.matcher(svg.generateStandaloneBadge(label, "", Map.of(), null));
        assertTrue(m.find());
        return Integer.parseInt(m.group(1));
    }

    private String gridRectWidth(String label) {
        String out = svg.generateBadgesGrid(List.of(new SvgService.BadgeItem(label, "")), 400, 10, Map.of(), false);
        Matcher m = RECT_WIDTH.matcher(out);
        assertTrue(m.find());
        return m.group(1);
    }

    @Test
    void shortLabelIgnoresSoftHyphenPadding() {
        assertEquals(standalone("Go"), standalone("Go" + SOFT_HYPHEN.repeat(4)));
    }

    @Test
    void longLabelIgnoresSoftHyphenPadding() {
        String label = "Infrastructure as Code";
        assertEquals(standalone(label), standalone(label + SOFT_HYPHEN.repeat(6)));
    }

    @Test
    void wideCapitalsGetEnoughRoom() {
        assertTrue(standalone("WWWWWWWWWW") > 24 + 120);
    }

    @Test
    void narrowGlyphsDoNotReserveWideSpace() {
        assertTrue(standalone("iiiiiiiiii") < standalone("nnnnnnnnnn"));
    }

    @Test
    void gridUsesTheSameWidthRule() {
        assertEquals(gridRectWidth("Go"), gridRectWidth("Go" + SOFT_HYPHEN.repeat(4)));
    }

    @Test
    void shortLabelIgnoresCombiningGraphemeJoinerPadding() {
        assertEquals(43, standalone("Go" + "͏".repeat(4)));
    }

    @Test
    void formatCharactersAndVariationSelectorsStayInvisible() {
        String padding = "­​‌‍‎‏⁠﻿︀️⃝";
        assertEquals(standalone("Go"), standalone("Go" + padding));
    }

    @Test
    void gridIgnoresCombiningGraphemeJoinerPadding() {
        assertEquals(gridRectWidth("Go"), gridRectWidth("Go" + "͏".repeat(4)));
    }
}
