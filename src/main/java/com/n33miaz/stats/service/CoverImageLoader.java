package com.n33miaz.stats.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Downloads cover art and embeds it as a small base64 image, shared by every music source so
 * the card looks the same whichever source fed it.
 */
final class CoverImageLoader {

    private static final Logger log = LoggerFactory.getLogger(CoverImageLoader.class);

    static final int DEFAULT_LIST_SIZE = 64;
    static final int DEFAULT_LAST_PLAYED_SIZE = 220;
    static final float DEFAULT_JPEG_QUALITY = 0.85f;
    static final int DEFAULT_MAX_ATTEMPTS = 8;
    private static final int ALBUM_CONCURRENCY = 4;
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

    private static final String ALBUM_PLACEHOLDER_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="160" height="160" viewBox="0 0 160 160">
              <rect width="160" height="160" rx="6" fill="%s"/>
              <rect width="160" height="160" rx="6" fill="#000" fill-opacity="0.18"/>
              <text x="80" y="80" text-anchor="middle" dominant-baseline="central"
                    font-family="Arial, Helvetica, sans-serif" font-size="64" font-weight="700" fill="#fff">%s</text>
            </svg>
            """;

    private static final String ARTIST_PLACEHOLDER_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="160" height="160" viewBox="0 0 160 160">
              <rect width="160" height="160" rx="6" fill="#161b22"/>
              <circle cx="80" cy="80" r="70" fill="%s"/>
              <circle cx="80" cy="80" r="70" fill="none" stroke="#fff" stroke-opacity="0.35" stroke-width="4"/>
              <text x="80" y="80" text-anchor="middle" dominant-baseline="central"
                    font-family="Arial, Helvetica, sans-serif" font-size="58" font-weight="700" fill="#fff">%s</text>
            </svg>
            """;

    /** Square tile unique to the album, so an album without art never borrows another picture. */
    static String albumPlaceholder(String name, String artist) {
        return svgDataUri(ALBUM_PLACEHOLDER_SVG.formatted(
                colorFor("album:" + name + "\0" + (artist == null ? "" : artist), 45, 58), initials(name)));
    }

    /** Round badge unique to the artist, drawn differently from the album tile. */
    static String artistPlaceholder(String name) {
        return svgDataUri(ARTIST_PLACEHOLDER_SVG.formatted(colorFor("artist:" + name, 65, 52), initials(name)));
    }

    private static String svgDataUri(String svg) {
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
    }

    private static String colorFor(String seed, int saturation, int lightness) {
        int hue = (int) Math.floorMod((long) seed.toLowerCase(Locale.ROOT).hashCode() * 2654435761L, 360L);
        java.awt.Color color = java.awt.Color.getHSBColor(hue / 360f, saturation / 100f, lightness / 100f);
        return "#%02x%02x%02x".formatted(color.getRed(), color.getGreen(), color.getBlue());
    }

    static String initials(String name) {
        StringBuilder letters = new StringBuilder();
        if (name != null) {
            for (String word : name.trim().split("\\s+")) {
                int index = 0;
                while (index < word.length()) {
                    int codePoint = word.codePointAt(index);
                    if (Character.isLetterOrDigit(codePoint)) {
                        letters.appendCodePoint(Character.toUpperCase(codePoint));
                        break;
                    }
                    index += Character.charCount(codePoint);
                }
                if (letters.codePointCount(0, letters.length()) >= 2) break;
            }
        }
        return letters.isEmpty() ? "?" : escape(letters.toString());
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private final WebClient webClient;
    private final Supplier<Cache> cache;
    private final Set<String> redirectHosts;
    private final int maxRedirects;
    private final float jpegQuality;
    private final int maxAttempts;

    /** An image that was actually loaded, with the source it came from. */
    record Loaded(String url, String image) {
    }

    /**
     * @param redirectHosts hosts (and their subdomains) whose redirects are followed over https;
     *                      redirects anywhere else end in the placeholder
     */
    CoverImageLoader(WebClient webClient, Supplier<Cache> cache, Set<String> redirectHosts, int maxRedirects) {
        this(webClient, cache, redirectHosts, maxRedirects, DEFAULT_JPEG_QUALITY);
    }

    CoverImageLoader(WebClient webClient, Supplier<Cache> cache, Set<String> redirectHosts, int maxRedirects,
                     float jpegQuality) {
        this(webClient, cache, redirectHosts, maxRedirects, jpegQuality, DEFAULT_MAX_ATTEMPTS);
    }

    /** @param maxAttempts most candidate downloads tried for one list entry, both candidate sources together */
    CoverImageLoader(WebClient webClient, Supplier<Cache> cache, Set<String> redirectHosts, int maxRedirects,
                     float jpegQuality, int maxAttempts) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.jpegQuality = jpegQuality;
        this.webClient = webClient;
        this.cache = cache;
        this.redirectHosts = redirectHosts;
        this.maxRedirects = maxRedirects;
    }

    static boolean isBlank(String url) {
        return url == null || url.isEmpty();
    }

    Mono<String> load(String url) {
        return load(url, DEFAULT_LIST_SIZE);
    }

    /**
     * Candidates are tried in order; the first that loads as a real image and is not in
     * {@code excludedImages} wins. Empty when none does.
     */
    Mono<Loaded> loadFirst(List<String> candidates, int maxSide, Set<String> excludedImages) {
        return Flux.fromIterable(candidates)
                .concatMap(url -> load(url, maxSide).map(image -> new Loaded(url, image)))
                .filter(loaded -> !FALLBACK_BASE64.equals(loaded.image()) && !excludedImages.contains(loaded.image()))
                .next();
    }

    Mono<String> load(String url, int maxSide) {
        if (isBlank(url)) {
            return Mono.just(FALLBACK_BASE64);
        }

        String cacheKey = url + "@" + maxSide;
        Cache images = cache.get();
        if (images != null) {
            String cachedImage = images.get(cacheKey, String.class);
            if (cachedImage != null) {
                return Mono.just(cachedImage);
            }
        }

        return fetch(url, maxRedirects)
                .timeout(Duration.ofSeconds(6))
                .flatMap(bytes -> Mono.fromCallable(() -> encodeCover(bytes, maxSide, jpegQuality))
                        .subscribeOn(Schedulers.boundedElastic()))
                .doOnNext(base64 -> {
                    if (images != null) images.put(cacheKey, base64);
                })
                .defaultIfEmpty(FALLBACK_BASE64)
                .onErrorResume(e -> {
                    log.warn("[Image Fallback] Falha em {} → vinil placeholder", url);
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

    static String encodeCover(byte[] bytes, int maxSide, float jpegQuality) throws IOException {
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

        double scale = Math.min(1.0, (double) Math.max(1, maxSide) / Math.max(original.getWidth(), original.getHeight()));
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
            var writers = ImageIO.getImageWritersByFormatName(format);
            if (!writers.hasNext()) {
                throw new IOException("Unsupported cover output format");
            }
            var writer = writers.next();
            try {
                writer.setOutput(output);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (!transparent && param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(Math.max(0f, Math.min(1f, jpegQuality)));
                }
                writer.write(null, new IIOImage(cover, null, null), param);
            } finally {
                writer.dispose();
            }
        }
        return "data:image/" + format + ";base64," + Base64.getEncoder().encodeToString(buffer.toByteArray());
    }

    record AlbumPick(String title, String artist, String plays, List<String> candidates,
                             Mono<List<String>> extraCandidates) {
    }

    record ArtistPick(String name, String plays, List<String> candidates, Mono<List<String>> extraCandidates) {
    }

    record ResolvedLists(List<LastFmService.SimpleItem> albums, List<LastFmService.SimpleItem> artists) {
    }

    /**
     * Albums go first and keep to their own art, then a generated tile. Artists take art that no
     * album (and no earlier artist) shows, then a generated badge, so the two columns never repeat
     * a picture.
     */
    Mono<ResolvedLists> resolveLists(List<AlbumPick> albumPicks, List<ArtistPick> artistPicks, int size) {
        return Mono.defer(() -> {
            Set<String> takenUrls = ConcurrentHashMap.newKeySet();
            Set<String> takenImages = ConcurrentHashMap.newKeySet();

            Mono<List<LastFmService.SimpleItem>> albums = Flux.fromIterable(albumPicks)
                    .flatMapSequential(pick -> firstImage(pick.candidates(), pick.extraCandidates(), size, Set.of(),
                            Set.of())
                            .map(loaded -> {
                                takenUrls.add(loaded.url());
                                takenImages.add(loaded.image());
                                return loaded.image();
                            })
                            .defaultIfEmpty(albumPlaceholder(pick.title(), pick.artist()))
                            .map(image -> {
                                takenImages.add(image);
                                return new LastFmService.SimpleItem(pick.title(), pick.artist(), image, pick.plays());
                            }), ALBUM_CONCURRENCY)
                    .collectList();
            return albums.flatMap(albumItems -> Flux.fromIterable(artistPicks)
                    .concatMap(pick -> firstImage(pick.candidates(), pick.extraCandidates(), size, takenUrls,
                            takenImages)
                            .map(loaded -> {
                                takenUrls.add(loaded.url());
                                takenImages.add(loaded.image());
                                return loaded.image();
                            })
                            .defaultIfEmpty(artistPlaceholder(pick.name()))
                            .map(image -> new LastFmService.SimpleItem(pick.name(), pick.plays(), image)))
                    .collectList()
                    .map(artistItems -> new ResolvedLists(albumItems, artistItems)));
        });
    }

    private Mono<Loaded> firstImage(List<String> primary, Mono<List<String>> secondary, int size,
                                                     Set<String> skippedUrls, Set<String> skippedImages) {
        List<String> first = usable(primary, skippedUrls).stream().limit(maxAttempts).toList();
        int left = maxAttempts - first.size();
        return loadFirst(first, size, skippedImages)
                .switchIfEmpty(Mono.defer(() -> left <= 0 ? Mono.empty() : secondary
                        .flatMap(extra -> loadFirst(usable(extra, skippedUrls).stream().limit(left).toList(), size,
                                skippedImages))));
    }

    private static List<String> usable(List<String> urls, Set<String> skippedUrls) {
        return urls.stream().filter(url -> !skippedUrls.contains(url)).distinct().toList();
    }
}
