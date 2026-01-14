package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Service
public class WakaTimeService {

    @Value("${wakatime.api-key}")
    private String apiKey;

    @Autowired
    private CacheManager cacheManager;

    private final WebClient webClient;

    public WakaTimeService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder
                .baseUrl("https://wakatime.com/api/v1")
                .build();
    }

    public Mono<WakaTimeSummaryResponse> getDailySummaries(String username, int days) {
        String cacheKey = username + "_" + days;
        Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_SUMMARY);

        if (cache != null) {
            var cached = cache.get(cacheKey, WakaTimeSummaryResponse.class);
            if (cached != null)
                return Mono.just(cached);
        }

        fetchDailySummariesFromApi(username, days, cacheKey).subscribe(
                success -> System.out.println("Cache updated (Waka Summary): " + cacheKey),
                error -> System.err.println("Background fetch failed (Waka Summary): " + error.getMessage()));

        return Mono.empty();
    }

    private Mono<WakaTimeSummaryResponse> fetchDailySummariesFromApi(String username, int days, String cacheKey) {
        LocalDate end = LocalDate.now();
        LocalDate start = end.minusDays(days);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        String url = "/users/" + username + "/summaries?start=" + start.format(fmt) + "&end=" + end.format(fmt);
        System.out.println("Fetching WakaTime: " + url);

        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/summaries")
                        .queryParam("api_key", apiKey)
                        .queryParam("start", start.format(fmt))
                        .queryParam("end", end.format(fmt))
                        .build(username))
                .retrieve()
                .bodyToMono(WakaTimeSummaryResponse.class)
                .doOnNext(response -> {
                    System.out.println("WakaTime Success for " + username);
                    Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_SUMMARY);
                    if (cache != null)
                        cache.put(cacheKey, response);
                })
                .doOnError(e -> {
                    System.err.println("ERRO WakaTime (" + username + "): " + e.getMessage());
                });
    }

    public Mono<WakaTimeAllTimeResponse> getAllTimeStats(String username) {
        Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_ALL_TIME);

        if (cache != null) {
            var cached = cache.get(username, WakaTimeAllTimeResponse.class);
            if (cached != null)
                return Mono.just(cached);
        }

        fetchAllTimeStatsFromApi(username).subscribe(
                success -> System.out.println("Cache updated (Waka AllTime): " + username),
                error -> System.err.println("Background fetch failed (Waka AllTime): " + error.getMessage()));

        return Mono.empty();
    }

    private Mono<WakaTimeAllTimeResponse> fetchAllTimeStatsFromApi(String username) {
        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/all_time_since_today")
                        .queryParam("api_key", apiKey)
                        .build(username))
                .retrieve()
                .bodyToMono(WakaTimeAllTimeResponse.class)
                .doOnNext(response -> {
                    Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_ALL_TIME);
                    if (cache != null)
                        cache.put(username, response);
                });
    }

    public Mono<WakaTimeStatsResponse> getWeeklyStats(String username) {
        Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_STATS);

        if (cache != null) {
            var cached = cache.get(username, WakaTimeStatsResponse.class);
            if (cached != null)
                return Mono.just(cached);
        }

        fetchWeeklyStatsFromApi(username).subscribe(
                success -> System.out.println("Cache updated (Waka Weekly): " + username),
                error -> System.err.println("Background fetch failed (Waka Weekly): " + error.getMessage()));

        return Mono.empty();
    }

    private Mono<WakaTimeStatsResponse> fetchWeeklyStatsFromApi(String username) {
        return webClient.get()
                .uri(uri -> uri.path("/users/{user}/stats/last_7_days")
                        .queryParam("api_key", apiKey)
                        .build(username))
                .retrieve()
                .bodyToMono(WakaTimeStatsResponse.class)
                .doOnNext(response -> {
                    Cache cache = cacheManager.getCache(CacheConfig.WAKATIME_STATS);
                    if (cache != null)
                        cache.put(username, response);
                });
    }

    // --- MÉTODOS REFRESH ---

    public Mono<Void> refreshDailySummaries(String username, int days) {
        String cacheKey = username + "_" + days;
        return fetchDailySummariesFromApi(username, days, cacheKey)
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