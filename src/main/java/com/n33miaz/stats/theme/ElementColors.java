package com.n33miaz.stats.theme;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Colour parameters of single card elements. Each one may be passed in the
 * request or set by a {@link Themes} preset under the same name; without a
 * value the card keeps its built-in colour.
 */
public final class ElementColors {

    /** A parameter, what it paints and the API routes that draw it. */
    public record Element(String name, String description, boolean list, List<String> routes) {
    }

    private static final Pattern HEX = Pattern.compile("^(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");

    private static final Map<String, Element> ELEMENTS = elements();

    private ElementColors() {
    }

    private static Map<String, Element> elements() {
        Map<String, Element> m = new LinkedHashMap<>();
        String stats = "stats layout/stats";
        String streak = "streak layout/stats";
        String pins = "pin layout/pins layout/showcase";
        String banner = "banner layout/showcase";

        add(m, "ring", "Rank ring and streak progress ring (default: title colour)", "stats " + streak);
        add(m, "rank_color", "Rank letter (default: text colour)", stats);
        add(m, "fire", "Flame icon (default: title colour)", streak);
        add(m, "fire_bg_color", "Circle behind the flame (default: background colour)", streak);
        add(m, "currStreakNum", "Current streak number (default: title colour)", streak);
        add(m, "sideNums", "Side numbers of the streak card (default: title colour)", streak);
        add(m, "sideLabels", "Side labels of the streak card; the shown colour comes from label_color", streak);
        add(m, "dates", "Date ranges (default: text colour)", streak);
        add(m, "label_color", "Labels (default: text colour)", "stats streak layout/stats langs");
        add(m, "value_color", "Values, pin footer text and language count (default: the element's usual colour)",
                stats + " " + pins + " langs");
        add(m, "desc_color", "Description, language shares and 'No Data' (default: text colour)", pins + " langs");
        add(m, "badge_color", "Coding time badge; plays and period badges of the music card (default: 39d353)",
                "stats " + streak + " music");
        add(m, "divider_color", "Column dividers (default: text colour)", streak + " langs music");
        add(m, "lang_color", "Language dot of a pin (default: language colour)", pins);
        addList(m, "lang_colors", "Comma separated colours of the Most Used chart, by position", "langs");
        addList(m, "focus_colors", "Comma separated colours of the Weekly Focus chart, by position", "langs");
        add(m, "logo_color", "Banner logo or monogram (default: title colour)", banner);
        add(m, "arrow_color", "Banner arrows (default: 39d353)", banner);
        add(m, "tag_color", "Banner tag text (default: title colour)", banner);
        add(m, "tag_bg_color", "Banner tag fill (default: title colour)", banner);
        add(m, "tag_border_color", "Banner tag border (default: title colour)", banner);
        add(m, "commits_color", "Commits line, area and points (default: title colour)", "graph");
        add(m, "grid_color", "Grid lines (default: title colour)", "graph");
        add(m, "overlap_point_color", "Point where commits and coding time meet (default: ffffff)", "graph");
        add(m, "tooltip_bg_color", "Tooltip fill (default: 0d1117)", "graph");
        add(m, "tooltip_border_color", "Tooltip border (default: 30363d)", "graph");
        add(m, "tooltip_date_color", "Tooltip date (default: c9d1d9)", "graph");
        add(m, "tooltip_text_color", "Tooltip values (default: 8b949e)", "graph");
        return m;
    }

    private static void add(Map<String, Element> m, String name, String description, String routes) {
        m.put(name, new Element(name, description, false, List.of(routes.split(" "))));
    }

    private static void addList(Map<String, Element> m, String name, String description, String routes) {
        m.put(name, new Element(name, description, true, List.of(routes.split(" "))));
    }

    /** All element parameters in documentation order. */
    public static List<Element> all() {
        return List.copyOf(ELEMENTS.values());
    }

    /** Whether the value is a hex colour without '#', safe to write into the SVG. */
    public static boolean isHex(String value) {
        return value != null && HEX.matcher(value).matches();
    }

    /** Copies the valid element colours of the request over those already present. */
    public static void apply(Map<String, String> colors, Map<String, String> request) {
        for (Element element : ELEMENTS.values()) {
            String value = request.get(element.name());
            if (value == null) {
                continue;
            }
            if (element.list()) {
                // An invalid entry stays empty so that later entries keep their position.
                String entries = Arrays.stream(value.split(",", -1))
                        .map(entry -> isHex(entry) ? entry : "")
                        .collect(Collectors.joining(","));
                if (entries.chars().anyMatch(c -> c != ',')) {
                    colors.put(element.name(), entries);
                }
            } else if (isHex(value)) {
                colors.put(element.name(), value);
            }
        }
    }
}
