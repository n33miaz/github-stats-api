package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * ListenBrainz reads need no token. {@code user} is the ListenBrainz account shown on the card; the
 * card stays empty until it is set.
 */
@ConfigurationProperties(prefix = "listenbrainz")
public record ListenBrainzProperties(
        @DefaultValue("https://api.listenbrainz.org") String baseUrl,
        @DefaultValue("") String user,
        @DefaultValue("github-stats-api/1.0") String userAgent,
        @DefaultValue("1000") int pageSize,
        @DefaultValue("5") int maxPages,
        @DefaultValue("100") int coverLookupListens,
        @DefaultValue("https://coverartarchive.org") String coverBaseUrl,
        @DefaultValue("250") int coverSize,
        @DefaultValue({"coverartarchive.org", "archive.org"}) List<String> coverRedirectHosts,
        @DefaultValue("3") int coverMaxRedirects,
        @DefaultValue("100") int statsReleaseGroups,
        @DefaultValue("10s") Duration recentTimeout,
        @DefaultValue("20s") Duration summaryTimeout,
        @DefaultValue("500") int lastPlayedCoverSource,
        @DefaultValue("220") int lastPlayedCoverSize,
        @DefaultValue("64") int listCoverSize,
        @DefaultValue("0.85") float jpegQuality,
        @DefaultValue("8") int coverMaxAttempts) {

    public static ListenBrainzProperties defaults() {
        return new ListenBrainzProperties("https://api.listenbrainz.org", "", "github-stats-api/1.0", 1000, 5, 100,
                "https://coverartarchive.org", 250, List.of("coverartarchive.org", "archive.org"), 3, 100,
                Duration.ofSeconds(10), Duration.ofSeconds(20), 500, 220, 64, 0.85f, 8);
    }

    public ListenBrainzProperties withUser(String newUser) {
        return new ListenBrainzProperties(baseUrl, newUser, userAgent, pageSize, maxPages, coverLookupListens,
                coverBaseUrl, coverSize, coverRedirectHosts, coverMaxRedirects, statsReleaseGroups, recentTimeout,
                summaryTimeout, lastPlayedCoverSource, lastPlayedCoverSize, listCoverSize, jpegQuality, coverMaxAttempts);
    }
}
