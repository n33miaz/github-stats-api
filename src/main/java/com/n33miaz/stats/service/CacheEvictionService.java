// service/CacheEvictionService.java

package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class CacheEvictionService {

    @Autowired
    private CacheManager cacheManager;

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

    // executa meia noite
    @Scheduled(cron = "0 0 0 * * *", zone = "America/Sao_Paulo")
    public void evictDailyCaches() {
        System.out.println("--- Iniciando limpeza diária de cache: " + LocalDateTime.now() + " ---");

        for (String cacheName : DAILY_REFRESH_CACHES) {
            var cache = cacheManager.getCache(cacheName);
            if (cache != null) {
                cache.clear();
                System.out.println("Cache limpo: " + cacheName);
            }
        }

        System.out.println("--- Limpeza de cache concluída ---");
    }
}