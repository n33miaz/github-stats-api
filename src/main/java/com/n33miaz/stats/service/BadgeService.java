package com.n33miaz.stats.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
public class BadgeService {

    private static final Logger log = LoggerFactory.getLogger(BadgeService.class);

    static final int DEFAULT_MAX_ICON_BYTES = 20 * 1024;
    static final int DEFAULT_MAX_ICON_NAME_LENGTH = 64;

    private static final Pattern SAFE_ICON_NAME = Pattern.compile("[a-z0-9+_-]+");

    private static final String SVG_DATA_PREFIX = "data:image/svg+xml;base64,";

    private static final Map<String, String> ICON_ALIASES = Map.ofEntries(
            Map.entry("c#", "csharp"),
            Map.entry("cdotsharp", "csharp"),
            Map.entry("c-sharp", "csharp"),
            Map.entry("cs", "csharp"),
            Map.entry("rs", "rust"),
            Map.entry("pwsh", "powershell"),
            Map.entry("ps", "powershell"));

    private static final List<String> BUNDLED_ICON_FILES = List.of("csharp", "rust", "powershell", "linux");

    private final WebClient webClient;

    @Value("${badge.icon.max-bytes:" + DEFAULT_MAX_ICON_BYTES + "}")
    private int maxIconBytes = DEFAULT_MAX_ICON_BYTES;

    @Value("${badge.icon.max-name-length:" + DEFAULT_MAX_ICON_NAME_LENGTH + "}")
    private int maxIconNameLength = DEFAULT_MAX_ICON_NAME_LENGTH;

    private static final class OversizeIconException extends RuntimeException {
        OversizeIconException(String url) {
            super("icon too large: " + url, null, false, false);
        }
    }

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

    /** True when {@code base64} is the placeholder returned for an unknown or failed icon. */
    public static boolean isFallbackIcon(String base64) {
        return FALLBACK_ICON_BASE64.equals(base64);
    }

    static {
        String gmailSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"#EA4335\"><path d=\"M24 4.5v15c0 .85-.65 1.5-1.5 1.5H1.5C.65 21 0 20.35 0 19.5v-15C0 3.65.65 3 1.5 3h21C23.35 3 24 3.65 24 4.5zM12 12.81L21.3 6.25h-18.6L12 12.81zM3.25 18h17.5V8.34L12.5 13.75 3.25 8.34V18z\"/></svg>";
        String gmailBase64 = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(gmailSvg.getBytes());

        String instagramSvg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"#E4405F\"><path d=\"M12 0C8.74 0 8.333.015 7.053.072 5.775.132 4.905.333 4.14.63c-.784.305-1.455.718-2.126 1.387C1.333 2.705.92 3.376.612 4.14c-.3.765-.5 1.635-.558 2.913-.06 1.28-.072 1.687-.072 4.947s.012 3.667.072 4.947c.06 1.278.258 2.148.558 2.913.306.765.718 1.455 1.387 2.126.67.67 1.342 1.075 2.126 1.387.765.3 1.635.5 2.913.558 1.28.058 1.687.072 4.947.072s3.667-.015 4.947-.072c1.278-.06 2.148-.258 2.913-.558.784-.305 1.455-.718 2.126-1.387.67-.67 1.076-1.342 1.387-2.126.3-.765.5-1.635.558-2.913.06-1.28.072-1.687.072-4.947s-.012-3.667-.072-4.947c-.06-1.278-.258-2.148-.558-2.913-.306-.765-.718-1.455-1.387-2.126C21.314 1.333 20.644.92 19.86.612c-.765-.3-1.635-.5-2.913-.558C15.667.015 15.26 0 12 0zm0 2.16c3.203 0 3.585.012 4.85.07 1.17.055 1.805.248 2.17.415.53.228.88.498 1.32.94.44.44.71.89.94 1.32.168.365.36.998.415 2.17.058 1.265.07 1.646.07 4.85s-.012 3.585-.07 4.85c-.055 1.17-.248 1.805-.415 2.17-.23.53-.5.88-.94 1.32-.44.44-.89.71-1.32.94-.365.168-.998.36-2.17.415-1.265.058-1.646.07-4.85.07s-3.585-.012-4.85-.07c-1.17-.055-1.805-.248-2.17-.415-.53-.23-.88-.5-1.32-.94s-.71-.89-.94-1.32c-.168-.365-.36-.998-.415-2.17-.058-1.265-.07-1.646-.07-4.85s.012-3.585.07-4.85c.055-1.17.248-1.805.415-2.17.23-.53.5-.88.94-1.32.44-.44.89-.71 1.32-.94.365-.168.998-.36 2.17-.415C8.415 2.172 8.797 2.16 12 2.16zm0 5.48c-2.49 0-4.5 2.01-4.5 4.5s2.01 4.5 4.5 4.5 4.5-2.01 4.5-4.5-2.01-4.5-4.5-4.5zm0 7.16c-1.473 0-2.66-1.187-2.66-2.66s1.187-2.66 2.66-2.66 2.66 1.187 2.66 2.66-1.187 2.66-2.66 2.66zm6.336-8.42c-.777 0-1.406.63-1.406 1.406s.63 1.406 1.406 1.406 1.406-.63 1.406-1.406-.63-1.406-1.406-1.406z\"/></svg>";
        String instagramBase64 = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(instagramSvg.getBytes());

        Map<String, String> icons = new java.util.HashMap<>();
        icons.put("gmail", gmailBase64);
        icons.put("instagram", instagramBase64);
        for (String name : BUNDLED_ICON_FILES) {
            icons.put(name, loadBundledIcon(name));
        }
        BUILT_IN_ICONS = Map.copyOf(icons);
    }

    private static String loadBundledIcon(String name) {
        try (InputStream in = BadgeService.class.getResourceAsStream("/badge-icons/" + name + ".svg")) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled icon: " + name);
            }
            return SVG_DATA_PREFIX + Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled icon: " + name, e);
        }
    }

    public BadgeService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder.build();
    }

    public Mono<String> getIconBase64(String iconName) {
        String normalizedName = iconName.toLowerCase(Locale.ROOT).replace(" ", "");
        normalizedName = ICON_ALIASES.getOrDefault(normalizedName, normalizedName.replace(".", "dot"));

        // built-in icons
        if (BUILT_IN_ICONS.containsKey(normalizedName)) {
            return Mono.just(BUILT_IN_ICONS.get(normalizedName));
        }

        if (!isSafeIconName(iconName, normalizedName)) {
            return Mono.just(FALLBACK_ICON_BASE64);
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

        // Oversized artwork is skipped in favour of the single-path monochrome icon.
        return downloadIcon(deviconOriginal, iconName)
                .onErrorResume(e -> e instanceof OversizeIconException
                        ? downloadIcon(simpleIcons, iconName).onErrorResume(e2 -> downloadIcon(deviconPlain, iconName))
                        : downloadIcon(deviconPlain, iconName).onErrorResume(e2 -> downloadIcon(simpleIcons, iconName)))
                .onErrorResume(e -> {
                    log.warn("Failed to download icon: {}", iconName);
                    return Mono.just(FALLBACK_ICON_BASE64);
                });
    }

    // The devicon URLs use the name as received, where "." and ".." are path segments.
    private boolean isSafeIconName(String iconName, String normalizedName) {
        return iconName.length() <= maxIconNameLength
                && normalizedName.length() <= maxIconNameLength
                && !iconName.equals(".")
                && !iconName.equals("..")
                && SAFE_ICON_NAME.matcher(normalizedName).matches();
    }

    private Mono<String> downloadIcon(String url, String cacheKey) {
        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .onErrorMap(BadgeService::exceedsCodecLimit, e -> new OversizeIconException(url))
                .filter(bytes -> bytes.length > 0)
                .switchIfEmpty(Mono.error(() -> new IllegalStateException("empty icon: " + url)))
                .flatMap(bytes -> {
                    if (bytes.length > maxIconBytes) {
                        return Mono.error(new OversizeIconException(url));
                    }
                    String base64 = SVG_DATA_PREFIX + Base64.getEncoder().encodeToString(bytes);
                    ETERNAL_ICON_CACHE.put(cacheKey, base64);
                    return Mono.just(base64);
                });
    }

    private static boolean exceedsCodecLimit(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof DataBufferLimitException) {
                return true;
            }
        }
        return false;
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