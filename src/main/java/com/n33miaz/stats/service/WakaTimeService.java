package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

@Service
public class WakaTimeService {

    @Value("${wakatime.api-key}")
    private String apiKey;

    @Autowired
    private CacheManager cacheManager;

    private final WebClient webClient;
    private final Clock clock;

    public WakaTimeService(WebClient.Builder webClientBuilder, Clock clock) {
        this.clock = clock;
        this.webClient = webClientBuilder.clone()
                .baseUrl("https://wakatime.com/api/v1")
                .build();
    }

    // ==================================================    // GET — real-first com fallback para cache stale (shadow)
    // ==================================================
    public Mono<WakaTimeSummaryResponse> getDailySummaries(String username, int days) {
        return getDailySummaries(username, days, ZonedDateTime.now(clock));
    }

    public Mono<WakaTimeSummaryResponse> getDailySummaries(String username, int days, ZonedDateTime requestTime) {
        return readThrough(
                CacheConfig.WAKATIME_SUMMARY,
                CacheConfig.WAKATIME_SUMMARY_FALLBACK,
                dailySummaryKey(username, days, requestTime),
                dailySummaryFallbackKey(username, days, requestTime),
                WakaTimeSummaryResponse.class,
                fetchDailySummariesFromApi(username, days, requestTime));
    }

    private String dailySummaryKey(String username, int days, ZonedDateTime requestTime) {
        return dailySummaryFallbackKey(username, days, requestTime) + ":" + requestTime.toLocalDate();
    }

    // Without a date, so stale data stays available after the day changes.
    private String dailySummaryFallbackKey(String username, int days, ZonedDateTime requestTime) {
        return username + ":" + days + ":" + requestTime.getZone();
    }

    public Mono<WakaTimeAllTimeResponse> getAllTimeStats(String username) {
        return readThrough(
                CacheConfig.WAKATIME_ALL_TIME,
                CacheConfig.WAKATIME_ALL_TIME_FALLBACK,
                username,
                WakaTimeAllTimeResponse.class,
                fetchAllTimeStatsFromApi(username));
    }

    public Mono<WakaTimeStatsResponse> getWeeklyStats(String username) {
        return readThrough(
                CacheConfig.WAKATIME_STATS,
                CacheConfig.WAKATIME_STATS_FALLBACK,
                username,
                WakaTimeStatsResponse.class,
                fetchWeeklyStatsFromApi(username));
    }

    /**
     * 1. Fresh cache hit → retorna direto.
     * 2. Tenta fetch real (com timeout curto).
     * 3. Em erro: cai no shadow cache (mesmo que stale).
     */
    private <T> Mono<T> readThrough(String freshName, String shadowName, String key,
                                    Class<T> type, Mono<T> fetcher) {
        return readThrough(freshName, shadowName, key, key, type, fetcher);
    }

    private <T> Mono<T> readThrough(String freshName, String shadowName, String key,
                                    String shadowKey, Class<T> type, Mono<T> fetcher) {
        Cache fresh = cacheManager.getCache(freshName);
        if (fresh != null) {
            T cached = fresh.get(key, type);
            if (cached != null) return Mono.just(cached);
        }

        return fetcher
                .timeout(Duration.ofSeconds(8))
                .onErrorResume(err -> {
                    System.err.println("WakaTime fetch failed (" + freshName + "/" + key + "): "
                            + err.getMessage() + " — tentando shadow cache");
                    Cache shadow = cacheManager.getCache(shadowName);
                    if (shadow != null) {
                        T stale = shadow.get(shadowKey, type);
                        if (stale != null) {
                            System.out.println("    ↳ servindo dado stale de " + shadowName);
                            return Mono.just(stale);
                        }
                    }
                    return Mono.empty();
                });
    }

    // ==================================================    // FETCH — chama API e popula fresh + shadow
    // ==================================================
    private Mono<WakaTimeSummaryResponse> fetchDailySummariesFromApi(
            String username, int days, ZonedDateTime requestTime) {
        LocalDate end = requestTime.toLocalDate();
        LocalDate start = end.minusDays(days);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/summaries")
                        .queryParam("start", start.format(fmt))
                        .queryParam("end", end.format(fmt))
                        .build(username))
                .headers(h -> h.set(HttpHeaders.AUTHORIZATION, authorizationHeader()))
                .retrieve()
                .bodyToMono(WakaTimeSummaryResponse.class)
                .doOnNext(response -> storeBoth(
                        CacheConfig.WAKATIME_SUMMARY,
                        CacheConfig.WAKATIME_SUMMARY_FALLBACK,
                        dailySummaryKey(username, days, requestTime),
                        dailySummaryFallbackKey(username, days, requestTime), response));
    }

    private Mono<WakaTimeAllTimeResponse> fetchAllTimeStatsFromApi(String username) {
        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/all_time_since_today")
                        .build(username))
                .headers(h -> h.set(HttpHeaders.AUTHORIZATION, authorizationHeader()))
                .retrieve()
                .bodyToMono(WakaTimeAllTimeResponse.class)
                .doOnNext(response -> storeBoth(
                        CacheConfig.WAKATIME_ALL_TIME,
                        CacheConfig.WAKATIME_ALL_TIME_FALLBACK,
                        username, response));
    }

    private Mono<WakaTimeStatsResponse> fetchWeeklyStatsFromApi(String username) {
        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/stats/last_7_days")
                        .build(username))
                .headers(h -> h.set(HttpHeaders.AUTHORIZATION, authorizationHeader()))
                .retrieve()
                .bodyToMono(WakaTimeStatsResponse.class)
                .doOnNext(response -> storeBoth(
                        CacheConfig.WAKATIME_STATS,
                        CacheConfig.WAKATIME_STATS_FALLBACK,
                        username, response));
    }

    private String authorizationHeader() {
        return "Basic " + Base64.getEncoder().encodeToString(apiKey.getBytes(StandardCharsets.UTF_8));
    }

    private void storeBoth(String freshName, String shadowName, String key, Object value) {
        storeBoth(freshName, shadowName, key, key, value);
    }

    private void storeBoth(String freshName, String shadowName, String key, String shadowKey, Object value) {
        Cache fresh = cacheManager.getCache(freshName);
        Cache shadow = cacheManager.getCache(shadowName);
        if (fresh != null) fresh.put(key, value);
        if (shadow != null) shadow.put(shadowKey, value);
    }

    // ==================================================    // REFRESH — chamado pelo CacheMaintenanceService
    // ==================================================
    public Mono<Void> refreshDailySummaries(String username, int days) {
        return Mono.defer(() -> fetchDailySummariesFromApi(username, days, ZonedDateTime.now(clock)))
                .then()
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar WakaTime Daily: " + e.getMessage());
                    return Mono.empty();
                });
    }

    public Mono<Void> refreshAllTimeStats(String username) {
        return fetchAllTimeStatsFromApi(username)
                .then()
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar WakaTime AllTime: " + e.getMessage());
                    return Mono.empty();
                });
    }

    public Mono<Void> refreshWeeklyStats(String username) {
        return fetchWeeklyStatsFromApi(username)
                .then()
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar WakaTime Weekly: " + e.getMessage());
                    return Mono.empty();
                });
    }
}
