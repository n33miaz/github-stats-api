package com.n33miaz.stats.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;
import java.util.List;

/**
 * Cache layer com TTLs específicos por domínio.
 *
 * Estratégia "fresh + shadow":
 *  - Caches "fresh" expiram em pouco tempo (forçam revalidação).
 *  - Caches "_fallback" são persistentes (sem TTL) e usados quando a API externa falha.
 *  - Imagens/ícones (alto custo de I/O, baixíssima volatilidade) ficam dias em cache.
 */
@Configuration
@EnableCaching
@EnableScheduling
public class CacheConfig {

    // --- Fresh caches (TTL curto/médio) ---
    public static final String GITHUB_REPO = "github_repo";
    public static final String GITHUB_STATS = "github_stats";
    public static final String GITHUB_STREAK = "github_streak";
    public static final String GITHUB_CONTRIB = "github_contrib";
    public static final String GITHUB_LANGS = "github_langs";
    public static final String GITHUB_WEEKLY_CODE = "github_weekly_code";
    public static final String GITHUB_WEEKLY_CODE_FAILURE = "github_weekly_code_failure";
    public static final String WAKATIME_SUMMARY = "wakatime_summary";
    public static final String WAKATIME_STATS = "wakatime_stats";
    public static final String WAKATIME_ALL_TIME = "wakatime_all_time";
    public static final String LASTFM_DATA = "lastfm_data";
    public static final String LASTFM_DASHBOARD = "lastfm_dashboard";
    public static final String LASTFM_STATIC = "lastfm_static";
    public static final String LASTFM_RECENT = "lastfm_recent";
    public static final String IMAGES = "images";
    public static final String BADGE_ICONS = "badge_icons";

    // --- Shadow / fallback caches (sem TTL — sobrevivem à expiração do fresh) ---
    public static final String GITHUB_REPO_FALLBACK = "github_repo_fallback";
    public static final String GITHUB_STATS_FALLBACK = "github_stats_fallback";
    public static final String GITHUB_STREAK_FALLBACK = "github_streak_fallback";
    public static final String GITHUB_CONTRIB_FALLBACK = "github_contrib_fallback";
    public static final String GITHUB_LANGS_FALLBACK = "github_langs_fallback";
    public static final String WAKATIME_SUMMARY_FALLBACK = "wakatime_summary_fallback";
    public static final String WAKATIME_STATS_FALLBACK = "wakatime_stats_fallback";
    public static final String WAKATIME_ALL_TIME_FALLBACK = "wakatime_all_time_fallback";
    public static final String LASTFM_STATIC_FALLBACK = "lastfm_static_fallback";
    public static final String LASTFM_RECENT_FALLBACK = "lastfm_recent_fallback";

    @Value("${stats.limits.weekly-code-failure-minutes:10}")
    private long weeklyCodeFailureMinutes = 10;

    @Bean
    public CacheManager cacheManager() {
        SimpleCacheManager manager = new SimpleCacheManager();
        manager.setCaches(List.of(
                // GitHub: dados "estáveis" no dia, expira a cada hora
                build(GITHUB_REPO, Duration.ofHours(6), 200),
                build(GITHUB_STATS, Duration.ofHours(1), 100),
                build(GITHUB_STREAK, Duration.ofMinutes(30), 100),
                build(GITHUB_CONTRIB, Duration.ofMinutes(30), 100),
                build(GITHUB_LANGS, Duration.ofHours(6), 100),
                build(GITHUB_WEEKLY_CODE, Duration.ofHours(1), 100),
                build(GITHUB_WEEKLY_CODE_FAILURE, Duration.ofMinutes(Math.max(0, weeklyCodeFailureMinutes)), 100),

                // WakaTime: API tem rate-limit; mantemos 30min de cache
                build(WAKATIME_SUMMARY, Duration.ofMinutes(30), 100),
                build(WAKATIME_STATS, Duration.ofMinutes(30), 100),
                build(WAKATIME_ALL_TIME, Duration.ofHours(2), 100),

                // Last.fm: música atual rotaciona rápido, top é semanal/mensal
                build(LASTFM_RECENT, Duration.ofSeconds(45), 50),
                build(LASTFM_STATIC, Duration.ofMinutes(30), 100),
                build(LASTFM_DATA, Duration.ofMinutes(5), 100),
                build(LASTFM_DASHBOARD, Duration.ofMinutes(2), 100),

                // Assets pesados: praticamente imutáveis
                build(IMAGES, Duration.ofDays(7), 1000),
                build(BADGE_ICONS, Duration.ofDays(30), 500),

                // Fallback caches: SEM expiração — sobrevivem para uso em modo degradado
                buildPersistent(GITHUB_REPO_FALLBACK, 200),
                buildPersistent(GITHUB_STATS_FALLBACK, 100),
                buildPersistent(GITHUB_STREAK_FALLBACK, 100),
                buildPersistent(GITHUB_CONTRIB_FALLBACK, 100),
                buildPersistent(GITHUB_LANGS_FALLBACK, 100),
                buildPersistent(WAKATIME_SUMMARY_FALLBACK, 100),
                buildPersistent(WAKATIME_STATS_FALLBACK, 100),
                buildPersistent(WAKATIME_ALL_TIME_FALLBACK, 100),
                buildPersistent(LASTFM_STATIC_FALLBACK, 100),
                buildPersistent(LASTFM_RECENT_FALLBACK, 50)));
        return manager;
    }

    private CaffeineCache build(String name, Duration ttl, int maxSize) {
        return new CaffeineCache(name,
                Caffeine.newBuilder()
                        .expireAfterWrite(ttl)
                        .maximumSize(maxSize)
                        .build());
    }

    private CaffeineCache buildPersistent(String name, int maxSize) {
        return new CaffeineCache(name,
                Caffeine.newBuilder()
                        .maximumSize(maxSize)
                        .build());
    }
}
