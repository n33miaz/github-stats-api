package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.StatusProperties;
import org.junit.jupiter.api.Test;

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
            "Fixture-Owner");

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
}
