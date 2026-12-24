package com.n33miaz.stats.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers, in memory, the outcome of the latest upstream call behind each fresh cache.
 * Only instants and a short error label are kept: no keys, user names, URLs or error messages.
 *
 * <p>Callers must record only calls whose input the public cannot choose (the configured
 * owner, configured repositories), otherwise any visitor could mark a source as failing.
 * Allowed guests are not tracked: results are stored per cache, not per user, so a guest's
 * success would hide an owner failure and a guest's private profile would keep a source failing.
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

    /**
     * {@code lastError} describes the latest failure: the HTTP status and the provider's error code
     * (for example {@code HTTP 403, error 10}), or the exception type when there was no HTTP answer.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record SourceReport(String status, Long dataAgeSeconds,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastFailureAt, String lastError) {

        public SourceReport(String status, Long dataAgeSeconds, Instant lastFailureAt) {
            this(status, dataAgeSeconds, lastFailureAt, null);
        }
    }

    public record Report(String status, Map<String, SourceReport> sources) {
    }

    private record Outcome(Instant lastSuccess, Instant lastFailure, boolean failed, String lastError) {
    }

    private static final int MAX_ERROR_TEXT = 60;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Outcome> outcomes = new ConcurrentHashMap<>();
    private final Clock clock;
    private final StatusProperties staleAfter;
    private final AllowedUsers users;

    @Autowired
    public SourceHealthTracker(Clock clock, StatusProperties staleAfter, AllowedUsers users) {
        this.clock = clock;
        this.staleAfter = staleAfter;
        this.users = users;
    }

    /** Stand-in for services built outside the application context. */
    static SourceHealthTracker detached() {
        return new SourceHealthTracker(Clock.systemUTC(), StatusProperties.defaults(),
                new AllowedUsers("", "", AllowedUsers.DEFAULT_MAX_USERS));
    }

    /** Exact match on purpose: upstream APIs may reject other spellings of the owner. */
    boolean isOwner(String user) {
        return users.owner().equals(user);
    }

    /** Same exact match, against the owner's login at {@code provider}. */
    boolean isOwner(UpstreamBudget.Provider provider, String user) {
        return users.owner(provider).equals(user);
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

    void failure(String cacheName, String scope, Throwable error) {
        failure(scoped(cacheName, scope), error);
    }

    void success(String cacheName) {
        Instant now = clock.instant();
        outcomes.compute(cacheName, (name, previous) ->
                new Outcome(now, previous == null ? null : previous.lastFailure(), false,
                        previous == null ? null : previous.lastError()));
    }

    void failure(String cacheName) {
        failure(cacheName, (Throwable) null);
    }

    void failure(String cacheName, Throwable error) {
        Instant now = clock.instant();
        String label = describe(error);
        outcomes.compute(cacheName, (name, previous) ->
                new Outcome(previous == null ? null : previous.lastSuccess(), now, true, label));
    }

    /**
     * HTTP status plus the provider's {@code error} field, or the exception type. Never the exception
     * message: WebClient messages carry the request URL, and the Last.fm URL carries the API key.
     */
    static String describe(Throwable error) {
        if (error == null) return null;
        Throwable cause = error;
        while (!(cause instanceof WebClientResponseException) && cause.getCause() != null
                && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        if (cause instanceof WebClientResponseException response) {
            String code = providerError(response.getResponseBodyAsString());
            return "HTTP " + response.getStatusCode().value() + (code == null ? "" : ", error " + code);
        }
        return error.getClass().getSimpleName();
    }

    private static String providerError(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            JsonNode error = JSON.readTree(body).path("error");
            if (error.isIntegralNumber()) return error.asText();
            if (!error.isTextual()) return null;
            String text = error.asText().replaceAll("[^A-Za-z0-9 .,:'_-]", "").trim();
            if (text.isEmpty()) return null;
            return text.length() > MAX_ERROR_TEXT ? text.substring(0, MAX_ERROR_TEXT) : text;
        } catch (Exception e) {
            return null;
        }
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
        String lastError = null;
        boolean failing = false;
        for (var entry : outcomes.entrySet()) {
            if (!entry.getKey().startsWith(source.id() + "_")) {
                continue;
            }
            Outcome outcome = entry.getValue();
            newest = latest(newest, outcome.lastSuccess());
            if (outcome.lastFailure() != null && (lastFailure == null || outcome.lastFailure().isAfter(lastFailure))) {
                lastError = outcome.lastError();
            }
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
        return new SourceReport(status, age, lastFailure, lastError);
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
