package com.n33miaz.stats.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers, in memory, the outcome of the latest upstream call behind each fresh cache.
 * Only instants are kept: no keys, user names or error messages.
 *
 * <p>Callers must record only calls whose input the public cannot choose (the configured
 * owner, configured repositories), otherwise any visitor could mark a source as failing.
 */
@Component
public class SourceHealthTracker {

    public static final String OK = "ok";
    public static final String STALE = "stale";
    public static final String FAILING = "failing";

    /** Upstream sources; each cache name starts with the id of its source. */
    private enum Source {
        GITHUB, WAKATIME, LASTFM;

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SourceReport(String status, Long dataAgeSeconds,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastFailureAt) {
    }

    public record Report(String status, Map<String, SourceReport> sources) {
    }

    private record Outcome(Instant lastSuccess, Instant lastFailure, boolean failed) {
    }

    private final Map<String, Outcome> outcomes = new ConcurrentHashMap<>();
    private final Clock clock;
    private final StatusProperties staleAfter;
    private final Set<String> owners;

    @Autowired
    public SourceHealthTracker(Clock clock, StatusProperties staleAfter,
            @Value("${stats.allowed-users:}") String allowedUsers) {
        this.clock = clock;
        this.staleAfter = staleAfter;
        this.owners = UserRestrictionFilter.parseAllowedUsers(allowedUsers);
    }

    /** Stand-in for services built outside the application context. */
    static SourceHealthTracker detached() {
        return new SourceHealthTracker(Clock.systemUTC(), StatusProperties.defaults(), "");
    }

    /** Exact match on purpose: upstream APIs may reject other spellings of the owner. */
    boolean isOwner(String user) {
        return user != null && owners.contains(user);
    }

    /** Identity of one tracked request: the cache plus what distinguishes it (user, period, window). */
    static String scoped(String cacheName, String scope) {
        return cacheName + "#" + scope;
    }

    void success(String cacheName, String scope) {
        success(scoped(cacheName, scope));
    }

    void failure(String cacheName, String scope) {
        failure(scoped(cacheName, scope));
    }

    void success(String cacheName) {
        Instant now = clock.instant();
        outcomes.compute(cacheName, (name, previous) ->
                new Outcome(now, previous == null ? null : previous.lastFailure(), false));
    }

    void failure(String cacheName) {
        Instant now = clock.instant();
        outcomes.compute(cacheName, (name, previous) ->
                new Outcome(previous == null ? null : previous.lastSuccess(), now, true));
    }

    public Report report() {
        Instant now = clock.instant();
        Map<String, SourceReport> sources = new LinkedHashMap<>();
        for (Source source : Source.values()) {
            sources.put(source.id(), reportFor(source, now));
        }
        String overall = OK;
        for (SourceReport report : sources.values()) {
            if (FAILING.equals(report.status())) {
                overall = FAILING;
                break;
            }
            if (STALE.equals(report.status())) {
                overall = STALE;
            }
        }
        return new Report(overall, sources);
    }

    private SourceReport reportFor(Source source, Instant now) {
        Instant newest = null;
        Instant lastFailure = null;
        boolean failing = false;
        for (var entry : outcomes.entrySet()) {
            if (!entry.getKey().startsWith(source.id() + "_")) {
                continue;
            }
            Outcome outcome = entry.getValue();
            newest = latest(newest, outcome.lastSuccess());
            lastFailure = latest(lastFailure, outcome.lastFailure());
            failing |= outcome.failed();
        }
        Long age = newest == null ? null : Math.max(0, Duration.between(newest, now).toSeconds());
        String status;
        if (failing) {
            status = FAILING;
        } else if (newest == null || Duration.between(newest, now).compareTo(threshold(source)) > 0) {
            status = STALE;
        } else {
            status = OK;
        }
        return new SourceReport(status, age, lastFailure);
    }

    private Duration threshold(Source source) {
        return switch (source) {
            case GITHUB -> staleAfter.github();
            case WAKATIME -> staleAfter.wakatime();
            case LASTFM -> staleAfter.lastfm();
        };
    }

    private static Instant latest(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }
}
