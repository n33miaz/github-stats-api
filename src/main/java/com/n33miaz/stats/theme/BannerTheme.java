package com.n33miaz.stats.theme;

import java.util.HashMap;
import java.util.Map;

/**
 * Defaults of the project banner. {@link #LUMILIVRE}, with the book, belongs to the repositories
 * whose name starts with {@value #LUMILIVRE_PREFIX}; every other project gets {@link #NEUTRAL}.
 */
public enum BannerTheme {

    NEUTRAL("monogram", "2f81f7", ""),
    LUMILIVRE("book", "762075", "https://github.com/TCC-DS-2025");

    static final String LUMILIVRE_PREFIX = "lumilivre";

    private final String icon;
    private final String titleColor;
    private final String link;

    BannerTheme(String icon, String titleColor, String link) {
        this.icon = icon;
        this.titleColor = titleColor;
        this.link = link;
    }

    /** Theme of the repository, given as {@code name} or {@code owner/name}; a null name is neutral. */
    public static BannerTheme of(String repository) {
        if (repository == null) {
            return NEUTRAL;
        }
        String name = repository.substring(repository.lastIndexOf('/') + 1).strip();
        return name.regionMatches(true, 0, LUMILIVRE_PREFIX, 0, LUMILIVRE_PREFIX.length()) ? LUMILIVRE : NEUTRAL;
    }

    /** Symbol drawn when the request names none. */
    public String icon() {
        return icon;
    }

    public String titleColor() {
        return titleColor;
    }

    /** Address the banner links to, empty for no link. */
    public String link() {
        return link;
    }

    /** The given colours plus this theme's title colour when none was chosen. */
    public Map<String, String> withDefaults(Map<String, String> colors) {
        Map<String, String> result = new HashMap<>(colors);
        result.putIfAbsent("title_color", titleColor);
        return result;
    }
}
