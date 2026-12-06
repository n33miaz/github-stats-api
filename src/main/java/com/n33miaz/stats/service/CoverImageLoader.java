package com.n33miaz.stats.service;

import org.springframework.cache.Cache;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Downloads cover art and embeds it as a small base64 image, shared by every music source so
 * the card looks the same whichever source fed it.
 */
final class CoverImageLoader {

    static final int MAX_COVER_SIZE = 64;
    private static final int MAX_SOURCE_SIDE = 4096;
    private static final long MAX_SOURCE_PIXELS = 16_000_000L;

    /** Vinyl disc used only when every attempt to get a real cover failed. */
    private static final String FALLBACK_IMAGE_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="160" height="160" viewBox="0 0 160 160">
              <defs>
                <radialGradient id="vinyl" cx="50%" cy="50%" r="50%">
                  <stop offset="0%" stop-color="#2a2a2a"/>
                  <stop offset="60%" stop-color="#0d0d0d"/>
                  <stop offset="100%" stop-color="#000"/>
                </radialGradient>
              </defs>
              <rect width="160" height="160" rx="6" fill="#161b22"/>
              <circle cx="80" cy="80" r="64" fill="url(#vinyl)"/>
              <circle cx="80" cy="80" r="48" fill="none" stroke="#222" stroke-width="0.6"/>
              <circle cx="80" cy="80" r="36" fill="none" stroke="#222" stroke-width="0.6"/>
              <circle cx="80" cy="80" r="24" fill="none" stroke="#222" stroke-width="0.6"/>
              <circle cx="80" cy="80" r="14" fill="#762075"/>
              <circle cx="80" cy="80" r="3" fill="#0d1117"/>
            </svg>
            """;

    static final String FALLBACK_BASE64 = "data:image/svg+xml;base64," +
            Base64.getEncoder().encodeToString(FALLBACK_IMAGE_SVG.getBytes());

    private final WebClient webClient;
    private final Supplier<Cache> cache;
    private final Set<String> redirectHosts;
    private final int maxRedirects;

    /**
     * @param redirectHosts hosts (and their subdomains) whose redirects are followed over https;
     *                      redirects anywhere else end in the placeholder
     */
    CoverImageLoader(WebClient webClient, Supplier<Cache> cache, Set<String> redirectHosts, int maxRedirects) {
        this.webClient = webClient;
        this.cache = cache;
        this.redirectHosts = redirectHosts;
        this.maxRedirects = maxRedirects;
    }

    static boolean isBlank(String url) {
        return url == null || url.isEmpty();
    }

    Mono<String> load(String url) {
        if (isBlank(url)) {
            return Mono.just(FALLBACK_BASE64);
        }

        Cache images = cache.get();
        if (images != null) {
            String cachedImage = images.get(url, String.class);
            if (cachedImage != null) {
                return Mono.just(cachedImage);
            }
        }

        return fetch(url, maxRedirects)
                .timeout(Duration.ofSeconds(6))
                .flatMap(bytes -> Mono.fromCallable(() -> encodeCover(bytes))
                        .subscribeOn(Schedulers.boundedElastic()))
                .doOnNext(base64 -> {
                    if (images != null) images.put(url, base64);
                })
                .defaultIfEmpty(FALLBACK_BASE64)
                .onErrorResume(e -> {
                    System.err.println("[Image Fallback] Falha em " + url + " → vinil placeholder");
                    return Mono.just(FALLBACK_BASE64);
                });
    }

    private Mono<byte[]> fetch(String url, int redirectsLeft) {
        return webClient.get().uri(url).exchangeToMono(response -> {
            if (response.statusCode().is2xxSuccessful()) {
                return response.bodyToMono(byte[].class);
            }
            if (response.statusCode().is3xxRedirection()) {
                URI location = response.headers().asHttpHeaders().getLocation();
                if (location != null && redirectsLeft > 0) {
                    URI next = URI.create(url).resolve(location);
                    if (isAllowedRedirect(next)) {
                        return response.releaseBody().then(Mono.defer(() -> fetch(next.toString(), redirectsLeft - 1)));
                    }
                }
                return response.releaseBody().then(Mono.empty());
            }
            return response.createError();
        });
    }

    private boolean isAllowedRedirect(URI target) {
        String host = target.getHost();
        if (!"https".equalsIgnoreCase(target.getScheme()) || host == null) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        return redirectHosts.stream().anyMatch(allowed -> normalized.equals(allowed)
                || normalized.endsWith("." + allowed));
    }

    static String encodeCover(byte[] bytes) throws IOException {
        BufferedImage original;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("Unsupported cover image");
            }
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int sourceWidth = reader.getWidth(0);
                int sourceHeight = reader.getHeight(0);
                if (sourceWidth > MAX_SOURCE_SIDE || sourceHeight > MAX_SOURCE_SIDE
                        || (long) sourceWidth * sourceHeight > MAX_SOURCE_PIXELS) {
                    throw new IOException("Cover image dimensions exceed the limit");
                }
                original = reader.read(0);
            } finally {
                reader.dispose();
            }
        }

        double scale = Math.min(1.0, (double) MAX_COVER_SIZE / Math.max(original.getWidth(), original.getHeight()));
        int width = Math.max(1, (int) Math.round(original.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(original.getHeight() * scale));
        boolean transparent = original.getColorModel().hasAlpha();
        int imageType = transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage cover = new BufferedImage(width, height, imageType);
        Graphics2D graphics = cover.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(original, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }

        String format = transparent ? "png" : "jpeg";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(buffer)) {
            if (!ImageIO.write(cover, format, output)) {
                throw new IOException("Unsupported cover output format");
            }
        }
        return "data:image/" + format + ";base64," + Base64.getEncoder().encodeToString(buffer.toByteArray());
    }
}
