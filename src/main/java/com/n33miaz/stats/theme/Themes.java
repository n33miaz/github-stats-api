package com.n33miaz.stats.theme;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Colour presets selectable with the {@code theme} query parameter.
 *
 * <p>
 * The {@code n33miaz} preset is intentionally empty: every card keeps its
 * built-in defaults, so it is identical to passing no theme at all.
 *
 * <p>
 * Besides the five base colours, a preset may set any parameter listed in
 * {@link ElementColors}; explicit request parameters override it.
 */
public final class Themes {

    public static final String DEFAULT = "n33miaz";

    private static final Map<String, Map<String, String>> PRESETS = presets();

    private Themes() {
    }

    private static Map<String, Map<String, String>> presets() {
        Map<String, Map<String, String>> m = new LinkedHashMap<>();
        m.put(DEFAULT, Map.of());
        m.put("light", palette("2f80ed", "4c71f2", "434d58", "fffefe", "e4e2e2"));
        m.put("tokyonight", palette("70a5fd", "38bdae", "9aa5ce", "1a1b27", "2f334d"));
        m.put("dracula", palette("ff6e96", "79dafa", "f8f8f2", "282a36", "44475a"));
        m.put("nord", palette("81a1c1", "88c0d0", "d8dee9", "2e3440", "3b4252"));
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, String> palette(String title, String icon, String text, String bg, String border) {
        return Map.of("title_color", title, "icon_color", icon, "text_color", text,
                "bg_color", bg, "border_color", border);
    }

    /** Names of all available presets. */
    public static java.util.Set<String> names() {
        return PRESETS.keySet();
    }

    /**
     * Colours of the given preset. A null, blank or unknown name yields no colours.
     */
    public static Map<String, String> colors(String theme) {
        if (theme == null) {
            return Map.of();
        }
        return PRESETS.getOrDefault(theme.trim().toLowerCase(Locale.ROOT), Map.of());
    }
}
