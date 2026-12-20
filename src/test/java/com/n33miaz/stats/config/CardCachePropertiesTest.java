package com.n33miaz.stats.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

class CardCachePropertiesTest {

    @Test
    void usesTheDocumentedDefaults() {
        CardCacheProperties p = new CardCacheProperties();

        assertEquals(300, p.maxAgeFor("music"));
        assertEquals(3600, p.maxAgeFor("stats"));
        assertEquals(86400, p.maxAgeFor("badges"));
        assertEquals(3600, p.maxAgeFor("others"));
        assertEquals(3600, p.maxAgeFor("unknown"));
    }

    @Test
    void overridesKeepTheOtherDefaults() {
        CardCacheProperties p = new CardCacheProperties();
        p.setMaxAge(Map.of("music", 30));

        assertEquals(30, p.maxAgeFor("music"));
        assertEquals(86400, p.maxAgeFor("badges"));
    }
}
