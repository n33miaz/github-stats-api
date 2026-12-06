package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Age after which the newest data of a source counts as stale in
 * {@code /api/status}. The defaults leave room for two of the 4-hour refresh cycles.
 */
@ConfigurationProperties(prefix = "status.stale-after")
public record StatusProperties(
        @DefaultValue("9h") Duration github,
        @DefaultValue("9h") Duration wakatime,
        @DefaultValue("9h") Duration lastfm) {

    public static StatusProperties defaults() {
        Duration value = Duration.ofHours(9);
        return new StatusProperties(value, value, value);
    }
}
