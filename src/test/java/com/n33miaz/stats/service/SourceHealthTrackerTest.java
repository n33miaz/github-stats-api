package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class SourceHealthTrackerTest {

    private static final Instant START = Instant.parse("2026-03-10T12:00:00Z");

    private Instant now = START;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private final SourceHealthTracker tracker = new SourceHealthTracker(clock,
            new StatusProperties(Duration.ofHours(1), Duration.ofHours(2), Duration.ofHours(3)),
            new AllowedUsers("Fixture-Owner", "", 10));

    private SourceHealthTracker.SourceReport report(String source) {
        return tracker.report().sources().get(source);
    }

    private void succeedEverySource() {
        tracker.success(CacheConfig.GITHUB_STATS);
        tracker.success(CacheConfig.WAKATIME_STATS);
        tracker.success(CacheConfig.LASTFM_RECENT);
    }

    @Test
    void sourceWithoutDataIsStale() {
        assertThat(tracker.report().status()).isEqualTo("stale");
        assertThat(tracker.report().sources()).containsOnlyKeys("github", "wakatime", "lastfm");
        assertThat(report("github")).isEqualTo(new SourceHealthTracker.SourceReport("stale", null, null));
    }

    @Test
    void recentDataIsOkAndReportsItsAge() {
        succeedEverySource();
        now = START.plusSeconds(90);

        assertThat(tracker.report().status()).isEqualTo("ok");
        assertThat(report("lastfm")).isEqualTo(new SourceHealthTracker.SourceReport("ok", 90L, null));
    }

    @Test
    void eachSourceUsesItsOwnThreshold() {
        succeedEverySource();
        now = START.plus(Duration.ofHours(1));
        assertThat(report("github").status()).isEqualTo("ok");

        now = START.plus(Duration.ofHours(2)).plusSeconds(1);

        assertThat(report("github").status()).isEqualTo("stale");
        assertThat(report("wakatime").status()).isEqualTo("stale");
        assertThat(report("lastfm").status()).isEqualTo("ok");
        assertThat(tracker.report().status()).isEqualTo("stale");
    }

    @Test
    void failedCallMarksTheSourceUntilTheSameDataSucceeds() {
        succeedEverySource();
        now = START.plusSeconds(10);
        tracker.failure(CacheConfig.GITHUB_STATS);
        now = START.plusSeconds(20);
        tracker.success(CacheConfig.GITHUB_STREAK);

        assertThat(report("github"))
                .isEqualTo(new SourceHealthTracker.SourceReport("failing", 0L, START.plusSeconds(10)));
        assertThat(report("wakatime").status()).isEqualTo("ok");
        assertThat(tracker.report().status()).isEqualTo("failing");

        tracker.success(CacheConfig.GITHUB_STATS);

        assertThat(report("github"))
                .isEqualTo(new SourceHealthTracker.SourceReport("ok", 0L, START.plusSeconds(10)));
    }

    @Test
    void ownerMatchIsExact() {
        assertThat(tracker.isOwner("fixture-owner")).isTrue();
        assertThat(tracker.isOwner("Fixture-Owner")).isFalse();
        assertThat(tracker.isOwner("fixture-owner_7")).isFalse();
        assertThat(tracker.isOwner(null)).isFalse();
    }

    private static final String KEY = "0123456789abcdef0123456789abcdef";
    private static final URI KEYED_URL = URI.create("http://ws.audioscrobbler.com/2.0/?method=user.getrecenttracks&api_key=" + KEY);

    private static WebClientResponseException httpError(int status, String body) {
        return WebClientResponseException.create(status, "status " + status, new HttpHeaders(),
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8,
                org.springframework.http.HttpRequest.class.cast(new org.springframework.http.HttpRequest() {
                    @Override
                    public HttpMethod getMethod() {
                        return HttpMethod.GET;
                    }

                    @Override
                    public URI getURI() {
                        return KEYED_URL;
                    }

                    @Override
                    public java.util.Map<String, Object> getAttributes() {
                        return java.util.Map.of();
                    }

                    @Override
                    public HttpHeaders getHeaders() {
                        return new HttpHeaders();
                    }
                }));
    }

    @Test
    void failureReportsHttpStatusAndProviderErrorCode() {
        tracker.failure(CacheConfig.LASTFM_RECENT, httpError(403,
                "{\"message\":\"Pro Required - The owner of this API key must have an active Pro subscription\",\"error\":33}"));
        tracker.failure(CacheConfig.WAKATIME_STATS, httpError(401, "{\"error\":\"Unauthorized\"}"));

        assertThat(report("lastfm").lastError()).isEqualTo("HTTP 403, error 33");
        assertThat(report("wakatime").lastError()).isEqualTo("HTTP 401, error Unauthorized");
        assertThat(report("github").lastError()).isNull();
    }

    @Test
    void failureNeverReportsTheUrlOrTheKey() {
        tracker.failure(CacheConfig.LASTFM_RECENT, httpError(500, "<html>" + KEYED_URL + "</html>"));
        now = now.plusSeconds(1);
        tracker.failure(CacheConfig.LASTFM_STATIC, "owner_7day",
                new WebClientRequestException(new RuntimeException("refused " + KEYED_URL), HttpMethod.GET, KEYED_URL,
                        new HttpHeaders()));

        assertThat(report("lastfm").lastError()).isEqualTo("WebClientRequestException");
        now = now.plusSeconds(1);
        tracker.failure(CacheConfig.LASTFM_RECENT, httpError(500, "<html>" + KEYED_URL + "</html>"));
        assertThat(report("lastfm").lastError()).isEqualTo("HTTP 500").doesNotContain(KEY);
    }

    @Test
    void reportKeepsTheErrorOfTheNewestFailureAcrossCaches() {
        tracker.failure(CacheConfig.WAKATIME_STATS, httpError(401, "{\"error\":\"Unauthorized\"}"));
        now = now.plusSeconds(5);
        tracker.failure(CacheConfig.WAKATIME_ALL_TIME, new TimeoutException("slow"));

        assertThat(report("wakatime").lastError()).isEqualTo("TimeoutException");
        assertThat(report("wakatime").lastFailureAt()).isEqualTo(START.plusSeconds(5));
    }

    @Test
    void successKeepsTheLastErrorForReference() {
        tracker.failure(CacheConfig.LASTFM_RECENT, httpError(429, "{\"error\":29}"));
        now = now.plusSeconds(1);
        tracker.success(CacheConfig.LASTFM_RECENT);

        assertThat(report("lastfm").status()).isEqualTo("ok");
        assertThat(report("lastfm").lastError()).isEqualTo("HTTP 429, error 29");
    }
}
