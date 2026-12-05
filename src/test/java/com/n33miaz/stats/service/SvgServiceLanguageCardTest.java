package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.dto.WakaTimeStatsResponse.Data;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Item;
import com.n33miaz.stats.service.WeeklyFocus.Mode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class SvgServiceLanguageCardTest {

    private final SvgService svgService =
            new SvgService(Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC));

    private String card(Mode mode, Item... items) {
        return svgService.generateLanguageCard(
                List.of(), new Data(List.of(items), List.of(), null), Map.of(), false, null, mode, Set.of());
    }

    private static String legendColor(String svg, String name) {
        Matcher m = Pattern.compile(
                "fill=\"(#[0-9a-fA-F]{6})\" />\\s*<text[^>]*>" + Pattern.quote(name) + "</text>").matcher(svg);
        assertTrue(m.find(), "legend not found: " + name);
        return m.group(1);
    }

    @Test
    void groupedModeGivesScriptsWebAndDocsDistinctColors() {
        String svg = card(Mode.GROUPED,
                new Item("Shell", 20, "2 hrs"),
                new Item("HTML", 30, "3 hrs"),
                new Item("Markdown", 20, "2 hrs"),
                new Item("Java", 30, "3 hrs"));

        List<String> colors = List.of(
                legendColor(svg, "Scripts"), legendColor(svg, "Web"), legendColor(svg, "Docs"));

        assertEquals(3, Set.copyOf(colors).size(), colors.toString());
        assertTrue(!colors.contains("#858585"), colors.toString());
        assertEquals("#b07219", legendColor(svg, "Java"));
    }

    @Test
    void timeModeKeepsLanguageColors() {
        String svg = card(Mode.TIME, new Item("HTML", 50, "5 hrs"), new Item("Shell", 50, "5 hrs"));

        assertEquals("#e34c26", legendColor(svg, "HTML"));
        assertEquals("#89e051", legendColor(svg, "Shell"));
    }

    @Test
    void singleGroupAtFullShareDrawsAVisibleRing() {
        String svg = card(Mode.GROUPED, new Item("HTML", 50, "5 hrs"), new Item("CSS", 50, "5 hrs"));

        Matcher path = Pattern.compile("<path d='([^']*)'[^>]*class='donut-segment'").matcher(svg);
        assertTrue(path.find(), "donut segment not found");

        // An SVG arc whose end point equals its start point is not rendered.
        Matcher step = Pattern.compile(
                "M (\\S+ \\S+)|A \\S+ \\S+ \\S+ \\S+ \\S+ (\\S+ \\S+)").matcher(path.group(1));
        String current = null;
        int arcs = 0;
        while (step.find()) {
            if (step.group(1) != null) {
                current = step.group(1);
            } else {
                assertNotEquals(current, step.group(2), "degenerate arc: " + path.group(1));
                current = step.group(2);
                arcs++;
            }
        }
        assertTrue(arcs > 0, path.group(1));
    }
}
