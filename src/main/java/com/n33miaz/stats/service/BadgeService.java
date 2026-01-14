package com.n33miaz.stats.service;

import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class BadgeService {

    private final WebClient webClient;

    private static final Map<String, String> BUILT_IN_ICONS;

    private static final Map<String, String> ETERNAL_ICON_CACHE = new ConcurrentHashMap<>();

    private static final String FALLBACK_ICON_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="#8b949e" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="10"></circle>
                <path d="M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3"></path>
                <line x1="12" y1="17" x2="12.01" y2="17"></line>
            </svg>
            """;

    private static final String FALLBACK_ICON_BASE64 = "data:image/svg+xml;base64," +
            java.util.Base64.getEncoder().encodeToString(FALLBACK_ICON_SVG.getBytes());

    static {
        String gmailSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"#EA4335\"><path d=\"M24 4.5v15c0 .85-.65 1.5-1.5 1.5H1.5C.65 21 0 20.35 0 19.5v-15C0 3.65.65 3 1.5 3h21C23.35 3 24 3.65 24 4.5zM12 12.81L21.3 6.25h-18.6L12 12.81zM3.25 18h17.5V8.34L12.5 13.75 3.25 8.34V18z\"/></svg>";
        String gmailBase64 = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(gmailSvg.getBytes());

        String instagramSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"#E4405F\"><path d=\"M12 0C8.74 0 8.333.015 7.053.072 5.775.132 4.905.333 4.14.63c-.784.305-1.455.718-2.126 1.387C1.333 2.705.92 3.376.612 4.14c-.3.765-.5 1.635-.558 2.913-.06 1.28-.072 1.687-.072 4.947s.012 3.667.072 4.947c.06 1.278.258 2.148.558 2.913.306.765.718 1.455 1.387 2.126.67.67 1.342 1.075 2.126 1.387.765.3 1.635.5 2.913.558 1.28.058 1.687.072 4.947.072s3.667-.015 4.947-.072c1.278-.06 2.148-.258 2.913-.558.784-.305 1.455-.718 2.126-1.387.67-.67 1.076-1.342 1.387-2.126.3-.765.5-1.635.558-2.913.06-1.28.072-1.687.072-4.947s-.012-3.667-.072-4.947c-.06-1.278-.258-2.148-.558-2.913-.306-.765-.718-1.455-1.387-2.126C21.314 1.333 20.644.92 19.86.612c-.765-.3-1.635-.5-2.913-.558C15.667.015 15.26 0 12 0zm0 2.16c3.203 0 3.585.012 4.85.07 1.17.055 1.805.248 2.17.415.53.228.88.498 1.32.94.44.44.71.89.94 1.32.168.365.36.998.415 2.17.058 1.265.07 1.646.07 4.85s-.012 3.585-.07 4.85c-.055 1.17-.248 1.805-.415 2.17-.23.53-.5.88-.94 1.32-.44.44-.89.71-1.32.94-.365.168-.998.36-2.17.415-1.265.058-1.646.07-4.85.07s-3.585-.012-4.85-.07c-1.17-.055-1.805-.248-2.17-.415-.53-.23-.88-.5-1.32-.94s-.71-.89-.94-1.32c-.168-.365-.36-.998-.415-2.17-.058-1.265-.07-1.646-.07-4.85s.012-3.585.07-4.85c.055-1.17.248-1.805.415-2.17.23-.53.5-.88.94-1.32.44-.44.89-.71 1.32-.94.365-.168.998-.36 2.17-.415C8.415 2.172 8.797 2.16 12 2.16zm0 5.48c-2.49 0-4.5 2.01-4.5 4.5s2.01 4.5 4.5 4.5 4.5-2.01 4.5-4.5-2.01-4.5-4.5-4.5zm0 7.16c-1.473 0-2.66-1.187-2.66-2.66s1.187-2.66 2.66-2.66 2.66 1.187 2.66 2.66-1.187 2.66-2.66 2.66zm6.336-8.42c-.777 0-1.406.63-1.406 1.406s.63 1.406 1.406 1.406 1.406-.63 1.406-1.406-.63-1.406-1.406-1.406z\"/></svg>";
        String instagramBase64 = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(instagramSvg.getBytes());

        BUILT_IN_ICONS = Map.of(
                "gmail", gmailBase64,
                "instagram", instagramBase64);
    }

    public BadgeService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder.build();
    }

    public Mono<String> getIconBase64(String iconName) {
        String normalizedName = iconName.toLowerCase().replace(" ", "").replace(".", "dot");

        // ícones embutidos
        if (BUILT_IN_ICONS.containsKey(normalizedName)) {
            return Mono.just(BUILT_IN_ICONS.get(normalizedName));
        }

        // cache
        if (ETERNAL_ICON_CACHE.containsKey(iconName)) {
            return Mono.just(ETERNAL_ICON_CACHE.get(iconName));
        }

        // web
        String deviconOriginal = String.format(
                "https://cdn.jsdelivr.net/gh/devicons/devicon@latest/icons/%s/%s-original.svg", iconName, iconName);
        String deviconPlain = String.format("https://cdn.jsdelivr.net/gh/devicons/devicon@latest/icons/%s/%s-plain.svg",
                iconName, iconName);
        String simpleIcons = String.format("https://cdn.simpleicons.org/%s", normalizedName);

        return downloadAndCache(deviconOriginal, iconName)
                .onErrorResume(e -> downloadAndCache(deviconPlain, iconName))
                .onErrorResume(e -> downloadAndCache(simpleIcons, iconName))
                .onErrorReturn("");
    }

    private Mono<String> downloadAndCache(String url, String cacheKey) {
        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .map(bytes -> {
                    String base64 = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(bytes);
                    ETERNAL_ICON_CACHE.put(cacheKey, base64);
                    return base64;
                })
                .onErrorResume(e -> {
                    System.err.println("Erro ao baixar ícone: " + cacheKey);
                    return Mono.just(FALLBACK_ICON_BASE64);
                });
    }

    public Mono<String> fetchImageBase64(String url) {
        if (url == null || url.isEmpty())
            return Mono.just("");

        if (ETERNAL_ICON_CACHE.containsKey(url)) {
            return Mono.just(ETERNAL_ICON_CACHE.get(url));
        }

        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .map(bytes -> {
                    String base64 = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);
                    ETERNAL_ICON_CACHE.put(url, base64);
                    return base64;
                })
                .onErrorResume(e -> Mono.just(FALLBACK_ICON_BASE64));
    }
}