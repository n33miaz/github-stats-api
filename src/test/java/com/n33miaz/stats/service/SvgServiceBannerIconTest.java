package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class SvgServiceBannerIconTest {

    private static final String DATA_URI = "data:image/svg+xml;base64,PHN2Zy8+";
    private static final Pattern TITLE_Y = Pattern.compile("y=\"(\\d+)\" text-anchor=\"middle\" class=\"banner-title\"");

    private final SvgService svg = new SvgService(Clock.systemUTC());

    private String banner(String title, String icon) {
        return svg.generateProjectBanner(title, "Sub", "Tag", Map.of(), "https://example.test", icon);
    }

    private static int titleY(String out) {
        Matcher m = TITLE_Y.matcher(out);
        assertTrue(m.find(), out);
        return Integer.parseInt(m.group(1));
    }

    @Test
    void withoutIconTheMonogramIsDrawn() {
        String neutral = svg.generateProjectBanner("Demo", "Sub", "Tag", Map.of(), "https://example.test");
        assertEquals(neutral, banner("Demo", "monogram"));
        assertEquals(neutral, banner("Demo", null));
        assertFalse(neutral.contains("scale(0.5)"));
        assertTrue(banner("Demo", "book").contains("scale(0.5)"));
    }

    @Test
    void noneDrawsNoIconAndCentersTheContent() {
        String out = banner("Demo", "none");
        assertFalse(out.contains("scale(0.5)"));
        assertFalse(out.contains("banner-monogram"));
        assertFalse(out.contains("<image"));
        int withIcon = titleY(banner("Demo", "book"));
        int centered = titleY(out);
        assertTrue(centered < withIcon);
        // title top and tag bottom are symmetric around the vertical middle of the 280px canvas
        int top = centered - 24;
        int bottom = centered + 86;
        assertTrue(Math.abs((top + bottom) / 2 - 140) <= 2, "centered at " + centered);
    }

    @Test
    void monogramRendersTheInitials() {
        String out = banner("my-cool app", "monogram");
        assertTrue(out.contains("banner-monogram"));
        assertTrue(out.contains(">MC</text>"), out);
        assertFalse(out.contains("scale(0.5)"));
        assertEquals(titleY(banner("Demo", "book")), titleY(out));
        assertTrue(banner("Demo", "monogram").contains(">DE</text>"));
    }

    @Test
    void monogramEscapesMarkup() {
        String out = banner("<b>x", "monogram");
        assertFalse(out.contains("<b>"), out);
    }

    @Test
    void badgeIconIsDrawnAsImage() {
        String out = banner("Demo", DATA_URI);
        assertTrue(out.contains("<image"));
        assertTrue(out.contains("href=\"" + DATA_URI + "\""));
        assertFalse(out.contains("scale(0.5)"));
    }

    @Test
    void unknownIconFallsBackToNone() {
        assertEquals(banner("Demo", "none"), banner("Demo", "javascript:alert(1)"));
    }
}
