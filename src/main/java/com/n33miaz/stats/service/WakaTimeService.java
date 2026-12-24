package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.function.Function;
import java.util.function.Predicate;

@Service
public class WakaTimeService {

    private static final Logger log = LoggerFactory.getLogger(WakaTimeService.class);

    /**
     * A WakaTime payload together with the moment it was fetched.
     *
     * @param retryAt when to ask again for data that could not be read (then {@code data} is
     *        null), or null when the data is known
     */
    public record Timed<T>(T data, Instant fetchedAt, Instant retryAt) {
        public Timed(T data, Instant fetchedAt) {
            this(data, fetchedAt, null);
        }
    }

    @Value("${wakatime.api-key}")
    private String apiKey;

    /** WakaTime account that owns the API key and the OAuth token; its requests go to {@code /users/current}. */
    @Value("${wakatime.key-owner:" + UserRestrictionFilter.DEFAULT_ALLOWED_USER + "}")
    private String keyOwner = UserRestrictionFilter.DEFAULT_ALLOWED_USER;

    @Value("${wakatime.basic-timeout:8s}")
    private Duration basicTimeout = Duration.ofSeconds(8);

    @Value("${wakatime.stale-after:24h}")
    private Duration staleAfter = Duration.ofHours(24);

    @Value("${wakatime.missing-data-retry:1m}")
    private Duration missingDataRetry = Duration.ofMinutes(1);

    @Value("${wakatime.notice-zone:${app.timezone:America/Sao_Paulo}}")
    private ZoneId noticeZone = ZoneId.of("America/Sao_Paulo");

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private SourceHealthTracker sourceHealth = SourceHealthTracker.detached();

    @Autowired(required = false)
    private WakaTimeTokenProvider tokenProvider;

    private final WebClient webClient;
    private final Clock clock;

    static final String DEFAULT_BASE_URL = "https://wakatime.com/api/v1";

    private final UsageGuard guard;

    public WakaTimeService(WebClient.Builder webClientBuilder, Clock clock) {
        this(webClientBuilder, DEFAULT_BASE_URL, clock, null, null);
    }

    @Autowired
    public WakaTimeService(WebClient.Builder webClientBuilder,
            @Value("${wakatime.base-url:" + DEFAULT_BASE_URL + "}") String baseUrl, Clock clock,
            UpstreamBudget budget, UsageGuard guard) {
        this.clock = clock;
        this.guard = guard;
        WebClient.Builder builder = webClientBuilder.clone().baseUrl(baseUrl);
        if (budget != null) {
            builder.filter(budget.meter(UpstreamBudget.Provider.WAKATIME, baseUrl));
        }
        this.webClient = builder.build();
    }

    // =========================================================
    // GET — real-first com fallback para cache stale (shadow)
    // =========================================================

    public Mono<Timed<WakaTimeSummaryResponse>> getDailySummaries(String username, int days) {
        return getDailySummaries(username, days, ZonedDateTime.now(clock));
    }

    public Mono<Timed<WakaTimeSummaryResponse>> getDailySummaries(String username, int days, ZonedDateTime requestTime) {
        String cacheKey = dailySummaryKey(username, days, requestTime);
        String shadowKey = dailySummaryFallbackKey(username, days, requestTime);
        return readThrough(
                CacheConfig.WAKATIME_SUMMARY,
                CacheConfig.WAKATIME_SUMMARY_FALLBACK,
                cacheKey, shadowKey,
                isTrackedSummary(username, days),
                body -> isUsableSummary(body, days),
                fetchDailySummariesFromApi(username, days, requestTime, cacheKey, shadowKey));
    }

    private String dailySummaryKey(String username, int days, ZonedDateTime requestTime) {
        return dailySummaryFallbackKey(username, days, requestTime) + ":" + requestTime.toLocalDate();
    }

    // Without a date, so stale data stays available after the day changes.
    private String dailySummaryFallbackKey(String username, int days, ZonedDateTime requestTime) {
        return username + ":" + days + ":" + requestTime.getZone();
    }

    public Mono<Timed<WakaTimeAllTimeResponse>> getAllTimeStats(String username) {
        return readThrough(
                CacheConfig.WAKATIME_ALL_TIME,
                CacheConfig.WAKATIME_ALL_TIME_FALLBACK,
                username,
                isTrackedUser(username),
                WakaTimeService::isUsableStats, fetchAllTimeStatsFromApi(username));
    }

    public Mono<Timed<WakaTimeStatsResponse>> getWeeklyStats(String username) {
        return readThrough(
                CacheConfig.WAKATIME_STATS,
                CacheConfig.WAKATIME_STATS_FALLBACK,
                username,
                isTrackedUser(username),
                WakaTimeService::isUsableStats, fetchWeeklyStatsFromApi(username));
    }

    /** "data from &lt;date&gt;" when the payload is older than the threshold, null when fresh. */
    public String dataAgeNotice(Timed<?> timed) {
        if (timed == null || timed.fetchedAt() == null) return null;
        Duration timeUntilStale = timeUntilStale(timed);
        if (timeUntilStale == null || !timeUntilStale.isNegative()) return null;
        return "data from " + DateTimeFormatter.ISO_LOCAL_DATE.format(timed.fetchedAt().atZone(noticeZone));
    }

    /** How long a card drawn from {@code timed} stays valid; missing data only until the next try. */
    public Duration timeUntilStale(Timed<?> timed) {
        if (timed != null && timed.retryAt() != null) return Duration.between(clock.instant(), timed.retryAt());
        if (timed == null || timed.fetchedAt() == null) return null;
        return Duration.between(clock.instant(), timed.fetchedAt().plus(staleAfter));
    }

    /**
     * 1. Fresh cache hit → retorna direto.
     * 2. Tenta fetch real (com timeout curto).
     * 3. Em erro: cai no shadow cache (mesmo que stale).
     * 4. Without a shadow copy: empty when the profile has no data to show, else a value with {@code retryAt}.
     */
    private <T> Mono<Timed<T>> readThrough(String freshName, String shadowName, String key, boolean tracked,
                                           Predicate<Object> usable, Mono<Timed<T>> fetcher) {
        return readThrough(freshName, shadowName, key, key, tracked, usable, fetcher);
    }

    private <T> Mono<Timed<T>> readThrough(String freshName, String shadowName, String key, String shadowKey,
                                           boolean tracked, Predicate<Object> usable, Mono<Timed<T>> fetcher) {
        Timed<T> cached = lookup(freshName, key, usable);
        if (cached != null) return Mono.just(cached);

        return UsageGuard.gate(guard, UpstreamBudget.Provider.WAKATIME, fetcher)
                .switchIfEmpty(Mono.defer(() -> fallback(shadowName, shadowKey, usable, false)))
                .onErrorResume(err -> {
                    log.warn("WakaTime fetch failed ({}/{}): {} — tentando shadow cache",
                            freshName, key, err.getMessage());
                    if (tracked && !UsageGuard.skipped(err)) sourceHealth.failure(freshName, shadowKey, err);
                    return fallback(shadowName, shadowKey, usable, isWithoutData(err));
                });
    }

    private <T> Mono<Timed<T>> fallback(String shadowName, String shadowKey, Predicate<Object> usable,
                                        boolean withoutData) {
        Timed<T> stale = lookup(shadowName, shadowKey, usable);
        if (stale != null) {
            log.info("    ↳ servindo dado stale de {}", shadowName);
            return Mono.just(stale);
        }
        return withoutData ? Mono.empty() : Mono.just(new Timed<>(null, null, clock.instant().plus(missingDataRetry)));
    }

    /** WakaTime answered that the profile does not exist or does not publish this data; asking again soon is useless. */
    private static boolean isWithoutData(Throwable error) {
        return error instanceof WebClientResponseException.NotFound
                || error instanceof WebClientResponseException.Forbidden
                || error instanceof WebClientResponseException.BadRequest;
    }

    @SuppressWarnings("unchecked")
    private <T> Timed<T> lookup(String cacheName, String key, Predicate<Object> usable) {
        Cache cache = cacheManager.getCache(cacheName);
        Cache.ValueWrapper wrapper = cache != null ? cache.get(key) : null;
        return wrapper != null && wrapper.get() instanceof Timed<?> timed && usable.test(timed.data())
                ? (Timed<T>) timed : null;
    }

    // =========================================================
    // FETCH — chama API e popula fresh + shadow
    // =========================================================

    private Mono<Timed<WakaTimeSummaryResponse>> fetchDailySummariesFromApi(
            String username, int days, ZonedDateTime requestTime, String cacheKey, String shadowKey) {
        LocalDate end = requestTime.toLocalDate();
        LocalDate start = end.minusDays(days);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        return fetch(uri -> uri.path("/users/{user}/summaries")
                        .queryParam("start", start.format(fmt))
                        .queryParam("end", end.format(fmt))
                        .queryParam("timezone", "{zone}")
                        .build(apiUser(username), requestTime.getZone().getId()),
                WakaTimeSummaryResponse.class, body -> isUsableSummary(body, days),
                CacheConfig.WAKATIME_SUMMARY, CacheConfig.WAKATIME_SUMMARY_FALLBACK, cacheKey, shadowKey,
                isTrackedSummary(username, days));
    }

    private Mono<Timed<WakaTimeAllTimeResponse>> fetchAllTimeStatsFromApi(String username) {
        return fetch(uri -> uri.path("/users/{user}/all_time_since_today").build(apiUser(username)),
                WakaTimeAllTimeResponse.class, WakaTimeService::isUsableStats,
                CacheConfig.WAKATIME_ALL_TIME, CacheConfig.WAKATIME_ALL_TIME_FALLBACK, username, username,
                isTrackedUser(username));
    }

    private Mono<Timed<WakaTimeStatsResponse>> fetchWeeklyStatsFromApi(String username) {
        return fetch(uri -> uri.path("/users/{user}/stats/last_7_days").build(apiUser(username)),
                WakaTimeStatsResponse.class, WakaTimeService::isUsableStats,
                CacheConfig.WAKATIME_STATS, CacheConfig.WAKATIME_STATS_FALLBACK, username, username,
                isTrackedUser(username));
    }

    /** OAuth first when configured; the API key request otherwise or on any OAuth failure. */
    private <T> Mono<Timed<T>> fetch(Function<UriBuilder, URI> uri, Class<T> type, Predicate<Object> usable,
                                     String freshName, String shadowName, String key, String shadowKey,
                                     boolean tracked) {
        return viaOAuth(uri, type, usable)
                .switchIfEmpty(Mono.defer(() -> request(uri, authorizationHeader(), type, usable).timeout(basicTimeout)))
                .map(body -> new Timed<>(body, clock.instant()))
                .doOnNext(timed -> storeBoth(freshName, shadowName, key, shadowKey, timed, tracked));
    }

    private <T> Mono<T> viaOAuth(Function<UriBuilder, URI> uri, Class<T> type, Predicate<Object> usable) {
        if (tokenProvider == null || !tokenProvider.isConfigured()) return Mono.empty();
        return Mono.defer(tokenProvider::accessToken)
                .flatMap(token -> request(uri, "Bearer " + token, type, usable)
                        .doOnError(WebClientResponseException.Unauthorized.class,
                                e -> tokenProvider.invalidate(token)))
                .timeout(tokenProvider.attemptTimeout())
                .onErrorResume(UsageGuard::notSkipped, e -> {
                    log.warn("WakaTime OAuth request failed ({}); using the API key path",
                            WakaTimeTokenProvider.describe(e));
                    return Mono.empty();
                });
    }

    private <T> Mono<T> request(Function<UriBuilder, URI> uri, String authorization, Class<T> type,
                                Predicate<Object> usable) {
        return webClient.get()
                .uri(uri)
                .headers(h -> h.set(HttpHeaders.AUTHORIZATION, authorization))
                .retrieve()
                .toEntity(type)
                .filter(response -> response.getStatusCode().is2xxSuccessful()
                        && response.getStatusCode() != HttpStatus.ACCEPTED)
                .mapNotNull(HttpEntity::getBody)
                .filter(usable);
    }

    private static boolean isUsableStats(Object body) {
        return switch (body) {
            case WakaTimeAllTimeResponse response -> response.data() != null
                    && StringUtils.hasText(response.data().text())
                    && !Boolean.FALSE.equals(response.data().upToDate())
                    && (response.data().percentCalculated() == null || response.data().percentCalculated() >= 100);
            case WakaTimeStatsResponse response -> response.data() != null && response.data().languages() != null;
            case null, default -> false;
        };
    }

    private static boolean isUsableSummary(Object body, int days) {
        if (!(body instanceof WakaTimeSummaryResponse response)
                || response.data() == null || response.data().isEmpty()) return false;

        return response.data().stream().allMatch(day -> day != null && day.grandTotal() != null
                && day.range() != null && StringUtils.hasText(day.range().date())
                && (days == 0 || day.grandTotal().totalSeconds() != null))
                && (days != 0 || StringUtils.hasText(response.data().getLast().grandTotal().text()));
    }

    /**
     * The key owner is read through {@code current}: a username path only works while that
     * profile publishes the requested range, and a key from another account never matches it.
     */
    private String apiUser(String username) {
        return StringUtils.hasText(keyOwner)
                && AllowedUsers.fold(keyOwner.strip()).equals(AllowedUsers.fold(username)) ? "current" : username;
    }

    private String authorizationHeader() {
        String key = apiKey == null ? "" : apiKey.strip();
        return "Basic " + Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isTrackedUser(String username) {
        return sourceHealth.isOwner(UpstreamBudget.Provider.WAKATIME, username);
    }

    /** Only the windows warmed up by maintenance; the others are chosen by the visitor. */
    private boolean isTrackedSummary(String username, int days) {
        return (days == 0 || days == 7) && isTrackedUser(username);
    }

    private void storeBoth(String freshName, String shadowName, String key, String shadowKey, Object value,
                           boolean tracked) {
        Cache fresh = cacheManager.getCache(freshName);
        Cache shadow = cacheManager.getCache(shadowName);
        if (fresh != null) fresh.put(key, value);
        if (shadow != null) shadow.put(shadowKey, value);
        if (tracked) sourceHealth.success(freshName, shadowKey);
    }

    // =========================================================
    // REFRESH — chamado pelo CacheMaintenanceService
    // =========================================================
    public Mono<Void> refreshDailySummaries(String username, int days) {
        return Mono.defer(() -> {
                    ZonedDateTime now = ZonedDateTime.now(clock);
                    return fetchDailySummariesFromApi(username, days, now,
                            dailySummaryKey(username, days, now), dailySummaryFallbackKey(username, days, now));
                })
                .doOnError(e -> {
                    if (isTrackedSummary(username, days)) {
                        sourceHealth.failure(CacheConfig.WAKATIME_SUMMARY,
                                dailySummaryFallbackKey(username, days, ZonedDateTime.now(clock)), e);
                    }
                })
                .then()
                .onErrorResume(e -> {
                    log.warn("Erro ao atualizar WakaTime Daily: {}", e.getMessage());
                    return Mono.empty();
                });
    }

    public Mono<Void> refreshAllTimeStats(String username) {
        return fetchAllTimeStatsFromApi(username)
                .doOnError(e -> {
                    if (isTrackedUser(username)) sourceHealth.failure(CacheConfig.WAKATIME_ALL_TIME, username, e);
                })
                .then()
                .onErrorResume(e -> {
                    log.warn("Erro ao atualizar WakaTime AllTime: {}", e.getMessage());
                    return Mono.empty();
                });
    }

    public Mono<Void> refreshWeeklyStats(String username) {
        return fetchWeeklyStatsFromApi(username)
                .doOnError(e -> {
                    if (isTrackedUser(username)) sourceHealth.failure(CacheConfig.WAKATIME_STATS, username, e);
                })
                .then()
                .onErrorResume(e -> {
                    log.warn("Erro ao atualizar WakaTime Weekly: {}", e.getMessage());
                    return Mono.empty();
                });
    }
}
