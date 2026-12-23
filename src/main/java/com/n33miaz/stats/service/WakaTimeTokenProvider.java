package com.n33miaz.stats.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.n33miaz.stats.config.WakaTimeOAuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClientRequest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * Supplies the WakaTime OAuth access token. A configured personal access token
 * is returned as is; after WakaTime rejects it, it is left aside for the failure
 * back-off. Otherwise the configured refresh token is exchanged for an access
 * token and both are kept in
 * memory. The access token is reused until shortly before it expires; the
 * newest refresh token returned by WakaTime replaces the configured one. Any
 * failed renewal reuses a still-valid access token when available.
 * Exchanges are spaced by a minimum interval and run independently of the
 * caller, so a caller timeout never discards a rotated refresh token.
 */
@Component
public class WakaTimeTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(WakaTimeTokenProvider.class);

    /** Longest time a token is reused, whatever lifetime the token endpoint reports. */
    private static final Duration MAX_REPORTED_LIFETIME = Duration.ofDays(365);

    private final WakaTimeOAuthProperties properties;
    private final WebClient webClient;
    private final Clock clock;

    private String refreshToken;
    private AccessToken current;
    private Mono<String> inFlight;
    private Instant retryAfter = Instant.MIN;
    private Instant lastExchange = Instant.MIN;

    @Autowired
    public WakaTimeTokenProvider(WakaTimeOAuthProperties properties, WebClient.Builder webClientBuilder) {
        this(properties, webClientBuilder, Clock.systemUTC());
    }

    WakaTimeTokenProvider(WakaTimeOAuthProperties properties, WebClient.Builder webClientBuilder, Clock clock) {
        this.properties = properties;
        this.webClient = webClientBuilder.build();
        this.clock = clock;
        this.refreshToken = properties.getRefreshToken();
    }

    public boolean isConfigured() {
        return properties.isConfigured();
    }

    public Duration attemptTimeout() {
        return properties.getAttemptTimeout();
    }

    /** Emits a valid access token, or completes empty when OAuth is unavailable. */
    public synchronized Mono<String> accessToken() {
        if (!isConfigured()) return Mono.empty();
        Instant now = clock.instant();
        if (properties.hasAccessToken()) {
            return now.isBefore(retryAfter) ? Mono.empty() : Mono.just(properties.getAccessToken().strip());
        }
        if (current != null && now.isBefore(current.expiresAt().minus(properties.getRenewBefore()))) {
            return Mono.just(current.value());
        }
        if (inFlight != null) return inFlight.switchIfEmpty(Mono.defer(this::validCurrentToken));
        if (now.isBefore(retryAfter) || now.isBefore(lastExchange.plus(minExchangeInterval()))) {
            return Mono.defer(this::validCurrentToken);
        }
        lastExchange = now;
        Mono<String> exchange = exchange()
                .onErrorResume(e -> {
                    markFailure(e);
                    return Mono.empty();
                })
                // Before the result is delivered, so a caller that calls again at once starts a new exchange.
                .doOnTerminate(this::clearInFlight)
                .cache();
        inFlight = exchange;
        exchange.subscribe();
        return exchange.switchIfEmpty(Mono.defer(this::validCurrentToken));
    }

    private synchronized Mono<String> validCurrentToken() {
        return current != null && clock.instant().isBefore(current.expiresAt())
                ? Mono.just(current.value()) : Mono.empty();
    }

    /**
     * Drops the cached access token so a later call renews it. A token rejected
     * right after it was issued points to a lasting problem, so renewal then
     * waits for the failure back-off instead of exchanging again at once.
     */
    public synchronized void invalidate(String token) {
        Instant now = clock.instant();
        if (properties.hasAccessToken()) {
            if (properties.getAccessToken().strip().equals(token)) {
                retryAfter = now.plus(properties.getRetryAfterFailure());
                log.warn("WakaTime rejected the configured OAuth access token; using the API key path");
            }
            return;
        }
        if (current == null || !current.value().equals(token)) return;
        if (now.isBefore(current.issuedAt().plus(minExchangeInterval()))) {
            retryAfter = now.plus(properties.getRetryAfterFailure());
            log.warn("WakaTime rejected a freshly issued OAuth token; using the API key path");
        }
        current = null;
    }

    private Duration minExchangeInterval() {
        Duration configured = properties.getMinExchangeInterval();
        return configured.compareTo(properties.getRenewBefore()) >= 0 ? configured : properties.getRenewBefore();
    }

    private Mono<String> exchange() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getClientId());
        form.add("client_secret", properties.getClientSecret());
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        if (StringUtils.hasText(properties.getRedirectUri())) {
            form.add("redirect_uri", properties.getRedirectUri());
        }
        return webClient.post()
                .uri(properties.getTokenUrl())
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .httpRequest(request -> {
                    // The shared client's shorter response timeout would otherwise cut the exchange off.
                    if (request.getNativeRequest() instanceof HttpClientRequest nativeRequest) {
                        nativeRequest.responseTimeout(properties.getExchangeTimeout());
                    }
                })
                .retrieve()
                .bodyToMono(TokenResponse.class)
                .switchIfEmpty(Mono.error(new IllegalStateException("empty token response")))
                .timeout(properties.getExchangeTimeout())
                .map(this::store);
    }

    private synchronized String store(TokenResponse response) {
        // The previous refresh token may already be retired, so keep the new one before anything can fail.
        if (StringUtils.hasText(response.refreshToken())) {
            refreshToken = response.refreshToken();
        }
        String accessToken = text(response.accessToken());
        if (!StringUtils.hasText(accessToken)) {
            throw new IllegalStateException("token response without access_token");
        }
        Instant now = clock.instant();
        current = new AccessToken(accessToken, now, expiry(response, now));
        return current.value();
    }

    private Instant expiry(TokenResponse response, Instant now) {
        Instant reported = reportedExpiry(response, now);
        if (reported == null) return now.plus(properties.getDefaultTokenTtl());
        Instant latest = now.plus(MAX_REPORTED_LIFETIME);
        return reported.isBefore(latest) ? reported : latest;
    }

    /** Returns null when the response carries no usable lifetime. */
    private static Instant reportedExpiry(TokenResponse response, Instant now) {
        try {
            long seconds = (long) Double.parseDouble(text(response.expiresIn()));
            if (seconds > 0) return now.plusSeconds(seconds);
        } catch (RuntimeException ignored) {
            // missing, unreadable or out of range: fall through to expires_at
        }
        try {
            return OffsetDateTime.parse(text(response.expiresAt())).toInstant();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** Text of a JSON string or number; empty for a missing or any other value. */
    private static String text(Object value) {
        return value instanceof String || value instanceof Number ? value.toString() : "";
    }

    private synchronized void markFailure(Throwable e) {
        retryAfter = clock.instant().plus(properties.getRetryAfterFailure());
        log.warn("WakaTime OAuth token refresh failed ({})", describe(e));
    }

    static String describe(Throwable e) {
        return e instanceof WebClientResponseException w
                ? "HTTP " + w.getStatusCode().value()
                : e.getClass().getSimpleName();
    }

    private synchronized void clearInFlight() {
        inFlight = null;
    }

    private record AccessToken(String value, Instant issuedAt, Instant expiresAt) {
    }

    /** Loosely typed so that an unexpected value elsewhere never discards the refresh token. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(
            @JsonProperty("access_token") Object accessToken,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("expires_in") Object expiresIn,
            @JsonProperty("expires_at") Object expiresAt) {
    }
}
