package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser cache lifetime, in seconds, per card type. Keys that are not
 * configured fall back to the defaults below; unknown card types use
 * {@code others}.
 */
@ConfigurationProperties(prefix = "cards.cache")
public class CardCacheProperties {

    public static final String MUSIC = "music";
    public static final String STATS = "stats";
    public static final String BADGES = "badges";
    public static final String OTHERS = "others";

    private Map<String, Integer> maxAge = defaults();

    private static Map<String, Integer> defaults() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put(MUSIC, 300);
        map.put(STATS, 3600);
        map.put(BADGES, 86400);
        map.put(OTHERS, 3600);
        return map;
    }

    public Map<String, Integer> getMaxAge() {
        return maxAge;
    }

    public void setMaxAge(Map<String, Integer> maxAge) {
        Map<String, Integer> merged = defaults();
        if (maxAge != null) {
            merged.putAll(maxAge);
        }
        this.maxAge = merged;
    }

    public int maxAgeFor(String cardType) {
        Integer value = maxAge.get(cardType);
        if (value == null) {
            value = maxAge.get(OTHERS);
        }
        return value == null ? 3600 : Math.max(value, 0);
    }
}
