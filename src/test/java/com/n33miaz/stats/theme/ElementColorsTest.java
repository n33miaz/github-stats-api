package com.n33miaz.stats.theme;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ElementColorsTest {

    @ParameterizedTest
    @ValueSource(strings = { "", "red", "#fff", "12345", "fff\" onload=\"x", ",," })
    void invalidValuesKeepWhatIsAlreadySet(String invalid) {
        Map<String, String> preset = new HashMap<>();
        Map<String, String> request = new HashMap<>();
        ElementColors.all().forEach(e -> {
            preset.put(e.name(), "123456");
            request.put(e.name(), invalid);
        });
        Map<String, String> colors = new HashMap<>(preset);

        ElementColors.apply(colors, request);

        assertEquals(preset, colors);
    }

    @Test
    void listsKeepValidEntriesInTheirPosition() {
        Map<String, String> colors = new HashMap<>();

        ElementColors.apply(colors, Map.of("lang_colors", "abc,nope,,123456"));

        assertEquals(Map.of("lang_colors", "abc,,,123456"), colors);
    }
}
