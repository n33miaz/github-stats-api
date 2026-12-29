package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.n33miaz.stats.style.CardStyle;
import com.n33miaz.stats.theme.ElementColors;

class ElementColorRenderingTest {

    private static final String NEW = "abcde1";

    private final SvgService service = new SvgService(SampleCard.CLOCK);

    private static Arguments on(SampleCard card, String name, String... snippets) {
        return Arguments.of(card, name, snippets);
    }

    static Stream<Arguments> elements() {
        String stroke = "stroke=\"#" + NEW + "\"";
        String fill = "fill=\"#" + NEW + "\"";
        String css = "fill: #" + NEW + ";";
        return Stream.of(
                on(SampleCard.STATS, "ring", stroke + " stroke-width=\"6\" opacity", stroke + " stroke-width=\"6\" class"),
                on(SampleCard.STATS, "rank_color", "font: 800 24px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.STATS, "label_color", ".stat-label { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.STATS, "value_color", ".stat-value { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.STATS, "badge_color", fill + " fill-opacity=\"0.15\"", "font-weight=\"600\" " + fill),
                on(SampleCard.STREAK, "ring", stroke + " stroke-width=\"4\" stroke-opacity",
                        stroke + " stroke-width=\"4\" stroke-linecap"),
                on(SampleCard.STREAK, "fire", fill + " class=\"fire-anim\""),
                on(SampleCard.STREAK, "fire_bg_color", "r=\"14\" " + fill),
                on(SampleCard.STREAK, "currStreakNum", "class=\"big-stat\" " + fill + ">4<"),
                on(SampleCard.STREAK, "sideNums", "class=\"big-stat\" " + fill + ">321<",
                        "class=\"big-stat\" " + fill + ">12<"),
                on(SampleCard.STREAK, "sideLabels", "class=\"stat-label\" " + fill),
                on(SampleCard.STREAK, "dates", "class=\"stat-dte\" " + fill),
                on(SampleCard.STREAK, "label_color", ".stat-label { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.STREAK, "badge_color", fill + " fill-opacity=\"0.15\"", "font-weight=\"600\" " + fill),
                on(SampleCard.STREAK, "divider_color", "x2=\"150\" y2=\"165\" " + stroke, "x2=\"300\" y2=\"165\" " + stroke),
                on(SampleCard.PIN, "value_color", ".stat-value { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.PIN, "desc_color", ".desc { font: 400 13px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.PIN, "lang_color", "r=\"5\" " + fill),
                on(SampleCard.PIN_NO_LANGUAGE, "lang_color", "r=\"5\" " + fill),
                on(SampleCard.BANNER, "logo_color", "<g " + fill + ">"),
                on(SampleCard.BANNER, "arrow_color", "stroke: #" + NEW + ";"),
                on(SampleCard.BANNER, "tag_color", ".banner-tag { font: 600 12px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.BANNER, "tag_bg_color", fill + " fill-opacity=\"0.1\""),
                on(SampleCard.BANNER, "tag_border_color", stroke + " stroke-opacity=\"0.3\""),
                on(SampleCard.LANGS, "label_color", ".stat-label { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; " + css,
                        "font: 600 10px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.LANGS, "value_color", "font: 700 18px 'Segoe UI', Ubuntu, Sans-Serif; " + css + " }\n    .center-lbl"),
                on(SampleCard.LANGS, "desc_color", ".desc { font: 400 13px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.LANGS, "divider_color", stroke + " stroke-width=\"1\""),
                on(SampleCard.BANNER_MONOGRAM, "logo_color", fill + " fill-opacity=\"0.15\" " + stroke, css),
                on(SampleCard.MUSIC, "badge_color", fill + " fill-opacity=\"0.15\"", "font-weight=\"bold\" " + fill,
                        "font-weight=\"600\" " + fill),
                on(SampleCard.MUSIC, "divider_color", stroke + " stroke-width=\"1\" stroke-opacity=\"0.2\""),
                on(SampleCard.GRAPH, "commits_color", stroke + " stroke-width=\"4\"", "stop-color=\"#" + NEW + "\""),
                on(SampleCard.GRAPH, "grid_color", ".grid { stroke: #" + NEW + ";"),
                on(SampleCard.GRAPH, "overlap_point_color", "r=\"5\" " + fill),
                on(SampleCard.GRAPH, "tooltip_bg_color", ".tooltip-box { " + css),
                on(SampleCard.GRAPH, "tooltip_border_color", "stroke: #" + NEW + "; stroke-width: 1px;"),
                on(SampleCard.GRAPH, "tooltip_date_color",
                        ".tooltip-header { font: 600 11px 'Segoe UI', Ubuntu, Sans-Serif; " + css),
                on(SampleCard.GRAPH, "tooltip_text_color",
                        ".tooltip-text { font: 400 10px 'Segoe UI', Ubuntu, Sans-Serif; " + css));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("elements")
    void parameterPaintsItsElement(SampleCard card, String name, String[] snippets) {
        String actual = card.render(service, Map.of(name, NEW)).replace("\r\n", "\n");

        assertNotEquals(card.render(service, Map.of()), actual);
        for (String snippet : snippets) {
            assertTrue(normalize(actual).contains(normalize(snippet)), snippet + " not in " + actual);
        }
    }

    @Test
    void badgeFontKeepsTheBadgeColour() {
        for (SampleCard card : List.of(SampleCard.STATS, SampleCard.STREAK, SampleCard.MUSIC)) {
            String styled = CardStyle.apply(card.render(service, Map.of("badge_color", NEW)),
                    CardStyle.Variant.SOFT, CardStyle.BadgeFont.MONO);

            assertTrue(styled.contains("class=\"cs-time\" fill=\"#" + NEW + "\""), card + ": " + styled);
        }
    }

    private static String normalize(String svg) {
        return svg.replaceAll("\\s+", " ");
    }

    @Test
    void positionalColoursReplaceOnlyValidEntries() {
        String card = SampleCard.LANGS.render(service, Map.of("lang_colors", ",abcde2", "focus_colors", "abcde3"));

        assertTrue(card.contains("stroke='#b07219'") && card.contains("stroke='#abcde2'"), card);
        assertTrue(card.contains("fill=\"#abcde2\"") && !card.contains("#00ADD8"), card);
        assertTrue(card.contains("stroke='#abcde3'") && card.contains("fill=\"#abcde3\""), card);
        assertTrue(card.contains("stroke='#858585'"), card);
    }

    @Test
    void everyElementParameterHasARenderingCheck() {
        Set<String> checked = Stream.of(elements().map(a -> (String) a.get()[1]),
                Stream.of("lang_colors", "focus_colors"))
                .flatMap(s -> s).collect(Collectors.toSet());

        assertEquals(ElementColors.all().stream().map(ElementColors.Element::name).collect(Collectors.toSet()),
                checked);
    }

    @Test
    void everyElementParameterIsDocumented() throws Exception {
        String docs = Files.readString(Path.of("docs/parameters.md"), StandardCharsets.UTF_8);
        List<String> missing = new ArrayList<>();
        ElementColors.all().forEach(e -> {
            if (!docs.contains("| `" + e.name() + "` |")) {
                missing.add(e.name());
            }
        });

        assertEquals(List.of(), missing);
    }
}
