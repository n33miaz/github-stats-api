package com.n33miaz.stats.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ThemesTest {

    @Test
    void lightAppliesItsColours() {
        assertEquals(Map.of("title_color", "2f80ed", "icon_color", "4c71f2", "text_color", "434d58",
                "bg_color", "fffefe", "border_color", "e4e2e2"), Themes.colors("light"));
    }

    @Test
    void tokyonightAppliesItsColours() {
        assertEquals(Map.of("title_color", "70a5fd", "icon_color", "38bdae", "text_color", "9aa5ce",
                "bg_color", "1a1b27", "border_color", "2f334d"), Themes.colors("tokyonight"));
    }

    @Test
    void draculaAppliesItsColours() {
        assertEquals(Map.of("title_color", "ff6e96", "icon_color", "79dafa", "text_color", "f8f8f2",
                "bg_color", "282a36", "border_color", "44475a"), Themes.colors("dracula"));
    }

    @Test
    void nordAppliesItsColours() {
        assertEquals(Map.of("title_color", "81a1c1", "icon_color", "88c0d0", "text_color", "d8dee9",
                "bg_color", "2e3440", "border_color", "3b4252"), Themes.colors("nord"));
    }

    @Test
    void defaultPresetAndMissingThemeAddNoColours() {
        assertTrue(Themes.colors("n33miaz").isEmpty());
        assertTrue(Themes.colors(null).isEmpty());
        assertTrue(Themes.colors("unknown").isEmpty());
    }

    @Test
    void lookupIsCaseInsensitive() {
        assertEquals(Themes.colors("nord"), Themes.colors(" NORD "));
    }

    @Test
    void allFivePresetsExist() {
        assertEquals(java.util.Set.of("n33miaz", "light", "tokyonight", "dracula", "nord"),
                java.util.Set.copyOf(Themes.names()));
    }
}
