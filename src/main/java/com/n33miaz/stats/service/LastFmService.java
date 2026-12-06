package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.LastFmResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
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
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;

@Service
public class LastFmService {

    private static final int MAX_COVER_SIZE = 64;
    private static final int MAX_SOURCE_SIDE = 4096;
    private static final long MAX_SOURCE_PIXELS = 16_000_000L;

    @Value("${lastfm.api-key}")
    private String apiKey;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private SourceHealthTracker sourceHealth = SourceHealthTracker.detached();

    private static final Set<String> KNOWN_PERIODS =
            Set.of("overall", "7day", "1month", "3month", "6month", "12month");

    private final WebClient webClient;

    /**
     * Hash que o Last.fm devolve quando NÃO tem capa real (avatar genérico de estrela).
     * Qualquer URL contendo isso é tratada como "sem imagem".
     */
    private static final String PLACEHOLDER_HASH = "2a96cbd8b46e442fc41c2b86b821562f";

    /**
     * Placeholder embutido — usado SOMENTE como último recurso (cadeia toda de fallbacks falhou).
     * Renderiza um disco de vinil estilizado com a inicial da faixa/artista.
     */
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

    private static final String FALLBACK_BASE64 = "data:image/svg+xml;base64," +
            java.util.Base64.getEncoder().encodeToString(FALLBACK_IMAGE_SVG.getBytes());

    public LastFmService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder.clone()
                .baseUrl("http://ws.audioscrobbler.com/2.0/")
                .build();
    }

    // =========================================================
    // MÉTODO PRINCIPAL — Dashboard
    // =========================================================
    public Mono<MusicDashboardData> getDashboardData(String username, String period) {
        Mono<StaticDashboardData> staticDataMono = getCachedStaticData(username, period);

        Mono<TrackInfo> recentTrackMono = getRecentTrackWithFallback(username);

        return Mono.zip(recentTrackMono, staticDataMono)
                .map(tuple -> new MusicDashboardData(tuple.getT1(), tuple.getT2().topArtists(),
                        tuple.getT2().topAlbums()));
    }

    // =========================================================
    // RECENT TRACK — com cache de "última música conhecida"
    // =========================================================

    private Mono<TrackInfo> getRecentTrackWithFallback(String username) {
        Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_RECENT);
        if (fresh != null) {
            TrackInfo cached = fresh.get(username, TrackInfo.class);
            if (cached != null) return Mono.just(cached);
        }

        return getRecentTrack(username)
                .flatMap(track -> getTrackPlayCount(username, track))
                .doOnNext(track -> storeRecent(username, track))
                .timeout(Duration.ofSeconds(6))
                .onErrorResume(err -> {
                    System.err.println("LastFM recent track failed: " + err.getMessage()
                            + " — caindo para shadow cache");
                    recordFailure(CacheConfig.LASTFM_RECENT, sourceHealth.isOwner(username), err);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_RECENT_FALLBACK);
                    if (shadow != null) {
                        TrackInfo stale = shadow.get(username, TrackInfo.class);
                        if (stale != null) {
                            // Marca como não-tocando (é dado histórico)
                            return Mono.just(new TrackInfo(
                                    stale.name(), stale.artist(), stale.album(),
                                    stale.imageBase64(), false, "Recently played",
                                    stale.userPlayCount()));
                        }
                    }
                    return Mono.just(new TrackInfo("No Track", "Unknown", "", FALLBACK_BASE64,
                            false, "—", 0));
                });
    }

    private void storeRecent(String username, TrackInfo track) {
        Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_RECENT);
        Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_RECENT_FALLBACK);
        if (fresh != null) fresh.put(username, track);
        if (shadow != null) shadow.put(username, track);
        if (sourceHealth.isOwner(username)) sourceHealth.success(CacheConfig.LASTFM_RECENT);
    }

    private boolean isTrackedStatic(String username, String period) {
        return sourceHealth.isOwner(username) && KNOWN_PERIODS.contains(period);
    }

    private static String staticScope(String username, String period) {
        return username + "_" + period;
    }

    private void recordStaticFailure(String username, String period, Throwable error) {
        if (isTrackedStatic(username, period)) {
            sourceHealth.failure(CacheConfig.LASTFM_STATIC, staticScope(username, period), error);
        }
    }

    private void recordFailure(String cacheName, boolean tracked, Throwable error) {
        if (tracked) sourceHealth.failure(cacheName, error);
    }

    private Mono<TrackInfo> getRecentTrack(String username) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "user.getrecenttracks")
                        .queryParam("user", username)
                        .queryParam("api_key", apiKey)
                        .queryParam("format", "json")
                        .queryParam("limit", "1").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .flatMap(response -> {
                    if (response.recenttracks() == null || response.recenttracks().track() == null)
                        return Mono.error(new IllegalStateException("Last.fm returned no recent tracks"));
                    if (response.recenttracks().track().isEmpty())
                        return Mono.just(new TrackInfo("No Track", "Unknown", "", FALLBACK_BASE64,
                                false, "Never", 0));

                    var track = response.recenttracks().track().get(0);
                    boolean isPlaying = track.attr() != null && "true".equals(track.attr().nowplaying());
                    String trackImageUrl = getImageUrl(track.images());
                    String albumName = track.album() != null ? track.album().name() : "";
                    String artistName = track.artist() != null ? track.artist().name() : "Unknown";

                    String timeAgo = isPlaying ? "Now Playing" : calculateTimeAgo(track.date());

                    return resolveCoverImage(trackImageUrl, artistName, albumName)
                            .map(imgBase64 -> new TrackInfo(
                                    track.name(),
                                    artistName,
                                    albumName,
                                    imgBase64,
                                    isPlaying,
                                    timeAgo,
                                    0));
                });
    }

    /**
     * Cadeia de fallback de imagem para a faixa atual:
     *  1. Capa que veio em user.getrecenttracks (se válida)
     *  2. artist.getTopAlbums → tenta match pelo nome do álbum; senão pega o álbum #1 com imagem
     *  3. Fallback embutido (disco de vinil estilizado)
     */
    private Mono<String> resolveCoverImage(String trackImageUrl, String artistName, String albumName) {
        if (!isInvalidImage(trackImageUrl)) {
            return downloadImageAsBase64(trackImageUrl)
                    .flatMap(b64 -> b64.isEmpty() || b64.equals(FALLBACK_BASE64)
                            ? fallbackToAlbumViaTopAlbums(artistName, albumName)
                            : Mono.just(b64));
        }
        return fallbackToAlbumViaTopAlbums(artistName, albumName);
    }

    private Mono<String> fallbackToAlbumViaTopAlbums(String artistName, String albumName) {
        if (artistName == null || artistName.isBlank()) return Mono.just(FALLBACK_BASE64);
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "artist.gettopalbums")
                        .queryParam("artist", artistName)
                        .queryParam("api_key", apiKey)
                        .queryParam("autocorrect", "1")
                        .queryParam("format", "json")
                        .queryParam("limit", "10").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .flatMap(resp -> {
                    if (resp.topalbums() != null && resp.topalbums().album() != null) {
                        if (albumName != null && !albumName.isBlank()) {
                            for (var alb : resp.topalbums().album()) {
                                if (alb.name() != null && alb.name().equalsIgnoreCase(albumName)) {
                                    String url = getImageUrl(alb.images());
                                    if (!isInvalidImage(url)) return downloadImageAsBase64(url);
                                }
                            }
                        }
                        for (var alb : resp.topalbums().album()) {
                            String url = getImageUrl(alb.images());
                            if (!isInvalidImage(url)) return downloadImageAsBase64(url);
                        }
                    }
                    return Mono.just(FALLBACK_BASE64);
                })
                .onErrorReturn(FALLBACK_BASE64);
    }

    private Mono<TrackInfo> getTrackPlayCount(String username, TrackInfo track) {
        if (track.name().equals("No Track"))
            return Mono.just(track);

        return webClient.get()
                .uri(uri -> uri.queryParam("method", "track.getInfo")
                        .queryParam("user", username)
                        .queryParam("artist", track.artist())
                        .queryParam("track", track.name())
                        .queryParam("api_key", apiKey)
                        .queryParam("format", "json").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .map(response -> {
                    int plays = 0;
                    if (response.track() != null && response.track().userplaycount() != null) {
                        try {
                            plays = Integer.parseInt(response.track().userplaycount());
                        } catch (Exception ignored) {
                        }
                    }
                    return new TrackInfo(track.name(), track.artist(), track.album(), track.imageBase64(),
                            track.isPlaying(), track.timeAgo(), plays);
                })
                .onErrorResume(e -> Mono.just(track));
    }

    // =========================================================
    // STATIC DASHBOARD (Top Artists + Top Albums)
    // =========================================================
    private Mono<StaticDashboardData> getCachedStaticData(String username, String period) {
        String cacheKey = username + "_" + period;
        Cache cache = cacheManager.getCache(CacheConfig.LASTFM_STATIC);

        if (cache != null) {
            StaticDashboardData cached = cache.get(cacheKey, StaticDashboardData.class);
            if (cached != null) return Mono.just(cached);
        }

        return fetchStaticDataFromApi(username, period)
                .timeout(Duration.ofSeconds(10))
                .onErrorResume(err -> {
                    System.err.println("LastFM static fetch failed: " + err.getMessage()
                            + " — caindo para shadow cache");
                    recordStaticFailure(username, period, err);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_STATIC_FALLBACK);
                    if (shadow != null) {
                        StaticDashboardData stale = shadow.get(cacheKey, StaticDashboardData.class);
                        if (stale != null) return Mono.just(stale);
                    }
                    return Mono.just(new StaticDashboardData(List.of(), List.of()));
                });
    }

    private Mono<StaticDashboardData> fetchStaticDataFromApi(String username, String period) {
        Mono<List<SimpleItem>> topArtistsMono = getTopArtists(username, period);
        Mono<List<SimpleItem>> topAlbumsMono = getTopAlbums(username, period);

        return Mono.zip(topArtistsMono, topAlbumsMono)
                .map(tuple -> new StaticDashboardData(tuple.getT1(), tuple.getT2()))
                .doOnNext(data -> {
                    String key = username + "_" + period;
                    Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_STATIC);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_STATIC_FALLBACK);
                    if (fresh != null) fresh.put(key, data);
                    if (shadow != null) shadow.put(key, data);
                    if (isTrackedStatic(username, period)) {
                        sourceHealth.success(CacheConfig.LASTFM_STATIC, staticScope(username, period));
                    }
                });
    }

    // --- ARTISTS ---
    public record StaticDashboardData(List<SimpleItem> topArtists, List<SimpleItem> topAlbums) {
    }

    private Mono<List<SimpleItem>> getTopArtists(String username, String period) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "user.gettopartists")
                        .queryParam("user", username)
                        .queryParam("api_key", apiKey)
                        .queryParam("period", period)
                        .queryParam("format", "json")
                        .queryParam("limit", "3").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .flatMapMany(response -> Flux.fromIterable(response.topartists().artist()))
                .concatMap(artist -> {
                    String artistName = artist.name();
                    String initialImgUrl = getImageUrl(artist.images());

                    Mono<String> imageDownloadMono;

                    if (isInvalidImage(initialImgUrl)) {
                        imageDownloadMono = fetchArtistTopAlbumImage(artistName)
                                .flatMap(url -> isInvalidImage(url)
                                        ? Mono.just(FALLBACK_BASE64)
                                        : downloadImageAsBase64(url));
                    } else {
                        imageDownloadMono = downloadImageAsBase64(initialImgUrl);
                    }

                    return imageDownloadMono
                            .map(base64 -> new SimpleItem(artistName, artist.playcount() + " plays", base64));
                })
                .collectList();
    }

    private Mono<String> fetchArtistTopAlbumImage(String artistName) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "artist.gettopalbums")
                        .queryParam("artist", artistName)
                        .queryParam("api_key", apiKey)
                        .queryParam("format", "json")
                        .queryParam("autocorrect", "1")
                        .queryParam("limit", "1").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .map(response -> {
                    if (response.topalbums() != null && response.topalbums().album() != null
                            && !response.topalbums().album().isEmpty()) {
                        return getImageUrl(response.topalbums().album().get(0).images());
                    }
                    return "";
                })
                .onErrorResume(e -> Mono.just(""));
    }

    // --- ALBUMS ---
    private Mono<List<SimpleItem>> getTopAlbums(String username, String period) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "user.gettopalbums")
                        .queryParam("user", username)
                        .queryParam("api_key", apiKey)
                        .queryParam("period", period)
                        .queryParam("format", "json")
                        .queryParam("limit", "3").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .flatMapMany(response -> Flux.fromIterable(response.topalbums().album()))
                .flatMapSequential(album -> {
                    String imgUrl = getImageUrl(album.images());
                    Mono<String> imgMono = isInvalidImage(imgUrl)
                            ? fetchArtistTopAlbumImage(album.artist().name())
                                .flatMap(url -> isInvalidImage(url)
                                        ? Mono.just(FALLBACK_BASE64)
                                        : downloadImageAsBase64(url))
                            : downloadImageAsBase64(imgUrl);
                    return imgMono.map(base64 -> new SimpleItem(album.name(), album.artist().name(), base64,
                            album.playcount() + " plays"));
                })
                .collectList();
    }

    // =========================================================
    // DOWNLOAD DE IMAGEM
    // =========================================================
    private Mono<String> downloadImageAsBase64(String url) {
        if (isInvalidImage(url)) {
            return Mono.just(FALLBACK_BASE64);
        }

        Cache cache = cacheManager.getCache(CacheConfig.IMAGES);
        if (cache != null) {
            String cachedImage = cache.get(url, String.class);
            if (cachedImage != null) {
                return Mono.just(cachedImage);
            }
        }

        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .timeout(Duration.ofSeconds(6))
                .flatMap(bytes -> Mono.fromCallable(() -> encodeCover(bytes))
                        .subscribeOn(Schedulers.boundedElastic()))
                .doOnNext(base64 -> {
                    if (cache != null) cache.put(url, base64);
                })
                .defaultIfEmpty(FALLBACK_BASE64)
                .onErrorResume(e -> {
                    System.err.println("[Image Fallback] Falha em " + url + " → vinil placeholder");
                    return Mono.just(FALLBACK_BASE64);
                });
    }

    private static String encodeCover(byte[] bytes) throws IOException {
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

    // =========================================================
    // UTILS
    // =========================================================
    private boolean isInvalidImage(String url) {
        return url == null || url.isEmpty() || url.contains(PLACEHOLDER_HASH);
    }

    private String getImageUrl(List<LastFmResponse.Image> images) {
        if (images == null) return "";
        return images.stream()
                .filter(img -> "extralarge".equals(img.size()) || "extra-large".equals(img.size())
                        || "large".equals(img.size()))
                .findFirst()
                .map(LastFmResponse.Image::url)
                .orElseGet(() -> images.stream()
                        .filter(img -> img.url() != null && !img.url().isBlank())
                        .findFirst().map(LastFmResponse.Image::url).orElse(""));
    }

    private String calculateTimeAgo(LastFmResponse.Date date) {
        if (date == null || date.uts() == null) return "";
        try {
            long uts = Long.parseLong(date.uts());
            Instant playedAt = Instant.ofEpochSecond(uts);
            Duration diff = Duration.between(playedAt, Instant.now());
            if (diff.toMinutes() < 1) return "Just now";
            if (diff.toMinutes() < 60) return diff.toMinutes() + " mins ago";
            if (diff.toHours() < 24) return diff.toHours() + " hours ago";
            return diff.toDays() + " days ago";
        } catch (Exception e) {
            return "";
        }
    }

    // --- RECORDS ---
    public record TrackInfo(String name, String artist, String album, String imageBase64, boolean isPlaying,
            String timeAgo, int userPlayCount) {
    }

    public record SimpleItem(String title, String subtitle, String imageBase64, String extraInfo) {
        public SimpleItem(String title, String subtitle, String imageBase64) {
            this(title, subtitle, imageBase64, null);
        }
    }

    public record MusicDashboardData(TrackInfo currentTrack, List<SimpleItem> topArtists, List<SimpleItem> topAlbums) {
    }

    // --- REFRESH ---
    public Mono<Void> refreshDashboardData(String username, String period) {
        return fetchStaticDataFromApi(username, period)
                .doOnError(e -> recordStaticFailure(username, period, e))
                .then(getRecentTrack(username)
                        .flatMap(track -> getTrackPlayCount(username, track))
                        .doOnNext(track -> storeRecent(username, track))
                        .doOnError(e -> recordFailure(CacheConfig.LASTFM_RECENT, sourceHealth.isOwner(username), e))
                        .then())
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar LastFM Dashboard: " + e.getMessage());
                    return Mono.empty();
                });
    }
}
