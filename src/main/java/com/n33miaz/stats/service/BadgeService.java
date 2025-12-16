package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.Base64;

@Service
public class BadgeService {

    @Autowired
    private CacheManager cacheManager;

    private final WebClient webClient;

    public BadgeService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder.build();
    }

    public Mono<String> getIconBase64(String iconName) {
        String normalizedName = iconName.toLowerCase().replace(" ", "").replace(".", "dot");

        Cache cache = cacheManager.getCache(CacheConfig.BADGE_ICONS);
        if (cache != null) {
            String cached = cache.get(iconName, String.class);
            if (cached != null)
                return Mono.just(cached);
        }

        // Original
        String deviconOriginal = String.format(
                "https://cdn.jsdelivr.net/gh/devicons/devicon@latest/icons/%s/%s-original.svg", iconName, iconName);

        // Plain
        String deviconPlain = String.format("https://cdn.jsdelivr.net/gh/devicons/devicon@latest/icons/%s/%s-plain.svg",
                iconName, iconName);

        // Fallback Shields.io
        String simpleIcons = String.format("https://cdn.simpleicons.org/%s", normalizedName);

        return downloadAndConvert(deviconOriginal, iconName)
                .onErrorResume(e -> downloadAndConvert(deviconPlain, iconName))
                .onErrorResume(e -> downloadAndConvert(simpleIcons, iconName))
                .onErrorReturn("");
    }

    private Mono<String> downloadAndConvert(String url, String cacheKey) {
        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .map(bytes -> {
                    String base64 = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(bytes);
                    Cache cache = cacheManager.getCache(CacheConfig.BADGE_ICONS);
                    if (cache != null)
                        cache.put(cacheKey, base64);
                    return base64;
                });
    }
}