package com.n33miaz.stats.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.concurrent.TimeUnit;

@Configuration
@EnableCaching
@EnableScheduling
public class CacheConfig {

    public static final String GITHUB_REPO = "github_repo";
    public static final String GITHUB_STATS = "github_stats";
    public static final String GITHUB_STREAK = "github_streak";
    public static final String GITHUB_CONTRIB = "github_contrib";
    public static final String GITHUB_LANGS = "github_langs";
    public static final String WAKATIME_SUMMARY = "wakatime_summary";
    public static final String WAKATIME_STATS = "wakatime_stats";
    public static final String WAKATIME_ALL_TIME = "wakatime_all_time";
    public static final String LASTFM_DATA = "lastfm_data";
    public static final String LASTFM_DASHBOARD = "lastfm_dashboard";
    public static final String LASTFM_STATIC = "lastfm_static";
    public static final String IMAGES = "images";
    public static final String BADGE_ICONS = "badge_icons";

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager cacheManager = new CaffeineCacheManager();

        cacheManager.setCaffeine(Caffeine.newBuilder()
                .expireAfterWrite(7, TimeUnit.DAYS)
                .maximumSize(1000));

        return cacheManager;
    }
}