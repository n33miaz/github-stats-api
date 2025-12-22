package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class CacheMaintenanceService {

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private GithubService githubService;

    @Autowired
    private WakaTimeService wakaTimeService;

    @Autowired
    private LastFmService lastFmService;

    private static final String MY_USER = "n33miaz";

    // renovação
    private static final List<String> DAILY_REFRESH_CACHES = List.of(
            CacheConfig.GITHUB_STATS,
            CacheConfig.GITHUB_STREAK,
            CacheConfig.GITHUB_CONTRIB,
            CacheConfig.GITHUB_LANGS,
            CacheConfig.WAKATIME_SUMMARY,
            CacheConfig.WAKATIME_STATS,
            CacheConfig.WAKATIME_ALL_TIME,
            CacheConfig.LASTFM_DASHBOARD,
            CacheConfig.LASTFM_STATIC);

    // limpeza
    @Scheduled(cron = "0 0 0 * * *", zone = "America/Sao_Paulo")
    public void evictDailyCaches() {
        System.out.println("--- [Maintenance] Iniciando limpeza de cache: " + LocalDateTime.now() + " ---");
        for (String cacheName : DAILY_REFRESH_CACHES) {
            var cache = cacheManager.getCache(cacheName);
            if (cache != null) {
                cache.clear();
            }
        }
        System.out.println("--- [Maintenance] Cache limpo. ---");
    }

    // aquecimento
    @Scheduled(cron = "0 0 4 * * *", zone = "America/Sao_Paulo")
    public void warmUpCache() {
        System.out.println("--- [Maintenance] Iniciando aquecimento de cache para " + MY_USER + " ---");

        Mono.when(
                // Stats
                githubService.fetchUserStats(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Stats Github atualizado")),
                wakaTimeService.getAllTimeStats(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Stats WakaTime atualizado")),

                // Streak
                githubService.fetchStreakStats(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Streak Github atualizado")),
                wakaTimeService.getDailySummaries(MY_USER, 0) // Hoje
                        .doOnSuccess(s -> System.out.println("✓ WakaTime Daily atualizado")),

                // Langs
                githubService.fetchTopLanguages(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Top Langs Github atualizado")),
                wakaTimeService.getWeeklyStats(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Weekly WakaTime atualizado")),

                // Contributions Graph
                githubService.fetchContributions(MY_USER)
                        .doOnSuccess(s -> System.out.println("✓ Contributions Graph atualizado")),
                wakaTimeService.getDailySummaries(MY_USER, 7)
                        .doOnSuccess(s -> System.out.println("✓ WakaTime 7 Days atualizado")),

                // Music Dashboard
                lastFmService.getDashboardData(MY_USER, "7day")
                        .doOnSuccess(s -> System.out.println("✓ LastFM Static Data atualizado")),

                // Banner
                githubService.fetchRepository(MY_USER, "lumilivre-web"),
                githubService.fetchRepository(MY_USER, "lumilivre-app"),
                githubService.fetchRepository(MY_USER, "lumilivre-api"))
                .doOnError(e -> System.err.println("Erro durante o aquecimento de cache: " + e.getMessage()))
                .doOnSuccess(v -> System.out.println("--- [Maintenance] Aquecimento concluído com sucesso! ---"))
                .subscribe(); // Dispara a execução
    }
}