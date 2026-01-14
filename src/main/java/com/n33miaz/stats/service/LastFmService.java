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

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

@Service
public class LastFmService {

    @Value("${lastfm.api-key}")
    private String apiKey;

    @Autowired
    private CacheManager cacheManager;

    private final WebClient webClient;

    private static final String PLACEHOLDER_HASH = "2a96cbd8b46e442fc41c2b86b821562f";

    private static final String FALLBACK_IMAGE_SVG = """
            <svg xmlns="http://www.w3.org/2000/svg" width="100" height="100" viewBox="0 0 100 100">
                <rect width="100" height="100" fill="#161b22" rx="4"/>
                <text x="50" y="45" font-family="Segoe UI, sans-serif" font-size="30" fill="#d73a49" text-anchor="middle">⚠️</text>
                <text x="50" y="75" font-family="Segoe UI, sans-serif" font-size="14" fill="#8b949e" text-anchor="middle">Reload</text>
            </svg>
            """;

    private static final String FALLBACK_BASE64 = "data:image/svg+xml;base64," +
            java.util.Base64.getEncoder().encodeToString(FALLBACK_IMAGE_SVG.getBytes());

    public LastFmService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder
                .baseUrl("http://ws.audioscrobbler.com/2.0/")
                .build();
    }

    // --- MÉTODO PRINCIPAL ---
    public Mono<MusicDashboardData> getDashboardData(String username, String period) {
        // busca os dados estáticos (Artistas e Álbuns com cache)
        Mono<StaticDashboardData> staticDataMono = getCachedStaticData(username, period);

        // busca música atual (sem cache)
        Mono<TrackInfo> recentTrackMono = getRecentTrack(username)
                .flatMap(track -> getTrackPlayCount(username, track))
                .onErrorResume(e -> {
                    return Mono.just(new TrackInfo("Error loading track", "Unknown", "", "", false, "", 0));
                });

        return Mono.zip(recentTrackMono, staticDataMono)
                .map(tuple -> new MusicDashboardData(tuple.getT1(), tuple.getT2().topArtists(),
                        tuple.getT2().topAlbums()));
    }

    private Mono<StaticDashboardData> getCachedStaticData(String username, String period) {
        String cacheKey = username + "_" + period;
        Cache cache = cacheManager.getCache(CacheConfig.LASTFM_STATIC);

        if (cache != null) {
            StaticDashboardData cached = cache.get(cacheKey, StaticDashboardData.class);
            if (cached != null) {
                return Mono.just(cached);
            }
        }

        return fetchStaticDataFromApi(username, period)
                .doOnNext(data -> {
                    if (cache != null) {
                        cache.put(cacheKey, data);
                        System.out.println("Cache updated (LastFM Static): " + cacheKey);
                    }
                });
    }

    private Mono<StaticDashboardData> fetchStaticDataFromApi(String username, String period) {
        Mono<List<SimpleItem>> topArtistsMono = getTopArtists(username, period);
        Mono<List<SimpleItem>> topAlbumsMono = getTopAlbums(username, period);

        return Mono.zip(topArtistsMono, topAlbumsMono)
                .map(tuple -> new StaticDashboardData(tuple.getT1(), tuple.getT2()))
                .doOnError(
                        error -> System.err.println("Background fetch failed (LastFM Static): " + error.getMessage()));
    }

    // --- RECENT TRACK ---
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
                    if (response.recenttracks() == null || response.recenttracks().track().isEmpty())
                        return Mono.just(new TrackInfo("No Track", "Unknown", "", "", false, "Never", 0));

                    var track = response.recenttracks().track().get(0);
                    boolean isPlaying = track.attr() != null && "true".equals(track.attr().nowplaying());
                    String imageUrl = getImageUrl(track.images());

                    String timeAgo = isPlaying ? "Now Playing" : calculateTimeAgo(track.date());

                    return downloadImageAsBase64(imageUrl)
                            .map(imgBase64 -> new TrackInfo(
                                    track.name(),
                                    track.artist().name(),
                                    track.album().name(),
                                    imgBase64,
                                    isPlaying,
                                    timeAgo,
                                    0));
                });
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
                        } catch (Exception e) {
                        }
                    }
                    return new TrackInfo(track.name(), track.artist(), track.album(), track.imageBase64(),
                            track.isPlaying(), track.timeAgo(), plays);
                })
                .onErrorResume(e -> Mono.just(track));
    }

    // --- ARTISTAS ---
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
                                .flatMap(this::downloadImageAsBase64);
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
                    return downloadImageAsBase64(imgUrl)
                            .map(base64 -> new SimpleItem(album.name(), album.artist().name(), base64,
                                    album.playcount() + " plays"));
                })
                .collectList();
    }

    // --- DOWNLOAD DE IMAGEM ---
    private Mono<String> downloadImageAsBase64(String url) {
        if (isInvalidImage(url)) {
            return Mono.just("");
        }

        // Pega do cache
        Cache cache = cacheManager.getCache(CacheConfig.IMAGES);
        if (cache != null) {
            String cachedImage = cache.get(url, String.class);
            if (cachedImage != null) {
                return Mono.just(cachedImage);
            }
        }

        // Baixa da web
        return webClient.get().uri(url).retrieve().bodyToMono(byte[].class)
                .map(bytes -> {
                    String base64 = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes);
                    if (cache != null) {
                        cache.put(url, base64);
                    }
                    return base64;
                })
                .onErrorResume(e -> {
                    System.out.println("      [Erro Download] Falha ao baixar imagem: " + url + " -> Usando Fallback");
                    return Mono.just(FALLBACK_BASE64);
                });
    }

    // --- UTILS ---
    private boolean isInvalidImage(String url) {
        return url == null || url.isEmpty() || url.contains(PLACEHOLDER_HASH);
    }

    private String getImageUrl(List<LastFmResponse.Image> images) {
        if (images == null)
            return "";
        return images.stream()
                .filter(img -> "extra-large".equals(img.size()) || "large".equals(img.size()))
                .findFirst()
                .map(LastFmResponse.Image::url)
                .orElse("");
    }

    private String calculateTimeAgo(LastFmResponse.Date date) {
        if (date == null || date.uts() == null)
            return "";
        try {
            long uts = Long.parseLong(date.uts());
            Instant playedAt = Instant.ofEpochSecond(uts);
            Duration diff = Duration.between(playedAt, Instant.now());
            if (diff.toMinutes() < 1)
                return "Just now";
            if (diff.toMinutes() < 60)
                return diff.toMinutes() + " mins ago";
            if (diff.toHours() < 24)
                return diff.toHours() + " hours ago";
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

    // --- MÉTODOS REFRESH ---

    public Mono<Void> refreshDashboardData(String username, String period) {
        return fetchStaticDataFromApi(username, period)
                .then()
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar LastFM Dashboard: " + e.getMessage());
                    return Mono.empty();
                });
    }
}