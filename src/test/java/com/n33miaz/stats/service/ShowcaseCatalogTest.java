package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.n33miaz.stats.config.ShowcaseProperties;

class ShowcaseCatalogTest {

    private static ShowcaseCatalog catalog(ShowcaseProperties properties, List<String> legacy) {
        ShowcaseCatalog c = new ShowcaseCatalog();
        ReflectionTestUtils.setField(c, "properties", properties);
        ReflectionTestUtils.setField(c, "legacyPins", legacy);
        return c;
    }

    @Test
    void builtInPresetKeepsGenericBannerAndLegacyPins() {
        ShowcaseCatalog c = catalog(new ShowcaseProperties("featured", List.of()), List.of("repo-a", "acme/repo-b"));

        var showcase = c.find(null).orElseThrow();

        assertEquals("featured", showcase.name());
        assertNull(showcase.banner());
        assertEquals(List.of(new ShowcaseCatalog.RepoRef(ShowcaseCatalog.DEFAULT_OWNER, "repo-a"),
                new ShowcaseCatalog.RepoRef("acme", "repo-b")), showcase.pins());
    }

    @Test
    void requestedPresetIsLimitedToSixPinsButWarmupKeepsAll() {
        List<String> seven = List.of("a", "b", "c", "d", "e", "f", "g");
        ShowcaseCatalog c = catalog(new ShowcaseProperties("featured", List.of()), seven);

        assertEquals(6, c.find(null).orElseThrow().pins().size());
        assertEquals(7, c.warmupRepositories().size());
    }

    @Test
    void configuredPresetsAreFoundByNameAndDefault() {
        ShowcaseCatalog c = catalog(new ShowcaseProperties("two", List.of(
                new ShowcaseProperties.Preset("one", "acme/one", List.of("acme/p1")),
                new ShowcaseProperties.Preset("two", "acme/two", List.of("acme/p2", "acme/p3")))), List.of());

        assertEquals("two", c.find("").orElseThrow().name());
        assertEquals("one", c.find("ONE").orElseThrow().name());
        assertEquals(new ShowcaseCatalog.RepoRef("acme", "two"), c.find("two").orElseThrow().banner());
        assertTrue(c.find("missing").isEmpty());
    }
}
