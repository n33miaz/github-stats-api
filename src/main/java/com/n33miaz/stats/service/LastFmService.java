package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.LastFmResponse;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.List;
import java.util.Set;

@Service
public class LastFmService implements MusicSource {

    private static final Logger log = LoggerFactory.getLogger(LastFmService.class);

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

    private static final String FALLBACK_BASE64 = CoverImageLoader.FALLBACK_BASE64;

    private final CoverImageLoader covers;

    static final String DEFAULT_BASE_URL = "http://ws.audioscrobbler.com/2.0/";

    private final UsageGuard guard;

    public LastFmService(WebClient.Builder webClientBuilder) {
        this(webClientBuilder, DEFAULT_BASE_URL, null, null);
    }

    @Autowired
    public LastFmService(WebClient.Builder webClientBuilder,
            @Value("${lastfm.base-url:" + DEFAULT_BASE_URL + "}") String baseUrl,
            UpstreamBudget budget, UsageGuard guard) {
        this.guard = guard;
        WebClient.Builder builder = webClientBuilder.clone().baseUrl(baseUrl);
        if (budget != null) {
            builder.filter(budget.meter(UpstreamBudget.Provider.LASTFM, baseUrl));
        }
        this.webClient = builder.build();
        this.covers = new CoverImageLoader(webClient,
                () -> cacheManager == null ? null : cacheManager.getCache(CacheConfig.IMAGES), Set.of(), 0);
    }

    @Override
    public String profileUrl(String username) {
        return "https://www.last.fm/user/" + username;
    }

    // =========================================================
    // MÉTODO PRINCIPAL — Dashboard
    // =========================================================
    @Override
    public Mono<MusicDashboardData> getDashboardData(String username, String rawPeriod) {
        String period = normalizePeriod(rawPeriod);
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

        return UsageGuard.gate(guard, UpstreamBudget.Provider.LASTFM, getRecentTrack(username)
                .flatMap(track -> getTrackPlayCount(username, track))
                .doOnNext(track -> storeRecent(username, track)))
                .timeout(Duration.ofSeconds(6))
                .onErrorResume(err -> {
                    log.warn("LastFM recent track failed: {} — caindo para shadow cache", err.getMessage());
                    recordFailure(CacheConfig.LASTFM_RECENT,
                            sourceHealth.isOwner(username) && !UsageGuard.skipped(err), err);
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

    /** Unknown periods use the 7-day window, so they must also share its cache entry. */
    private static String normalizePeriod(String period) {
        return period != null && KNOWN_PERIODS.contains(period) ? period : "7day";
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
                        return Mono.error(new IllegalStateException(describeMissing(response)));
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
                .onErrorReturn(UsageGuard::notSkipped, FALLBACK_BASE64);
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
                .onErrorReturn(UsageGuard::notSkipped, track);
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

        return UsageGuard.gate(guard, UpstreamBudget.Provider.LASTFM, fetchStaticDataFromApi(username, period))
                .timeout(Duration.ofSeconds(10))
                .onErrorResume(err -> {
                    log.warn("LastFM static fetch failed: {} — caindo para shadow cache", err.getMessage());
                    if (!UsageGuard.skipped(err)) recordStaticFailure(username, period, err);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_STATIC_FALLBACK);
                    if (shadow != null) {
                        StaticDashboardData stale = shadow.get(cacheKey, StaticDashboardData.class);
                        if (stale != null) return Mono.just(stale);
                    }
                    return Mono.just(new StaticDashboardData(List.of(), List.of()));
                });
    }

    private Mono<StaticDashboardData> fetchStaticDataFromApi(String username, String period) {
        return getTopLists(username, period)
                .map(lists -> new StaticDashboardData(lists.artists(), lists.albums()))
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

    public record StaticDashboardData(List<SimpleItem> topArtists, List<SimpleItem> topAlbums) {
    }

    private Mono<LastFmResponse> ranking(String method, String username, String period) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", method)
                        .queryParam("user", username)
                        .queryParam("api_key", apiKey)
                        .queryParam("period", period)
                        .queryParam("format", "json")
                        .queryParam("limit", "3").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class);
    }

    /**
     * Albums keep to their own art and artists take art no album shows, so the two columns never
     * repeat a picture; whatever is missing becomes a generated placeholder.
     */
    private Mono<CoverImageLoader.ResolvedLists> getTopLists(String username, String period) {
        return Mono.zip(ranking("user.gettopartists", username, period), ranking("user.gettopalbums", username, period))
                .flatMap(tuple -> {
                    List<CoverImageLoader.ArtistPick> artists = tuple.getT1().topartists().artist().stream()
                            .map(artist -> new CoverImageLoader.ArtistPick(artist.name(),
                                    artist.playcount() + " plays", validUrls(artist.images()),
                                    artistAlbumImages(artist.name())))
                            .toList();
                    List<CoverImageLoader.AlbumPick> albums = tuple.getT2().topalbums().album().stream()
                            .map(album -> new CoverImageLoader.AlbumPick(album.name(), album.artist().name(),
                                    album.playcount() + " plays", validUrls(album.images()), Mono.just(List.of())))
                            .toList();
                    return covers.resolveLists(albums, artists, CoverImageLoader.DEFAULT_LIST_SIZE);
                });
    }

    private List<String> validUrls(List<LastFmResponse.Image> images) {
        String url = getImageUrl(images);
        return isInvalidImage(url) ? List.of() : List.of(url);
    }

    /** Covers of the artist's own albums, used only when the artist has no picture of its own. */
    private Mono<List<String>> artistAlbumImages(String artistName) {
        return webClient.get()
                .uri(uri -> uri.queryParam("method", "artist.gettopalbums")
                        .queryParam("artist", artistName)
                        .queryParam("api_key", apiKey)
                        .queryParam("format", "json")
                        .queryParam("autocorrect", "1")
                        .queryParam("limit", "10").build())
                .retrieve()
                .bodyToMono(LastFmResponse.class)
                .map(response -> response.topalbums() == null || response.topalbums().album() == null
                        ? List.<String>of()
                        : response.topalbums().album().stream()
                                .flatMap(album -> validUrls(album.images()).stream()).toList())
                .onErrorReturn(UsageGuard::notSkipped, List.of());
    }

    // =========================================================
    // DOWNLOAD DE IMAGEM
    // =========================================================
    private Mono<String> downloadImageAsBase64(String url) {
        if (isInvalidImage(url)) {
            return Mono.just(FALLBACK_BASE64);
        }
        return covers.load(url, CoverImageLoader.DEFAULT_LAST_PLAYED_SIZE);
    }

    // =========================================================
    // UTILS
    // =========================================================
    private boolean isInvalidImage(String url) {
        return url == null || url.isEmpty() || url.contains(PLACEHOLDER_HASH);
    }

    private String getImageUrl(List<LastFmResponse.Image> images) {
        if (images == null) return "";
        for (String size : List.of("mega", "extralarge", "extra-large", "large")) {
            var match = images.stream()
                    .filter(img -> size.equals(img.size()) && img.url() != null && !img.url().isBlank()
                            && !isInvalidImage(img.url()))
                    .findFirst();
            if (match.isPresent()) return match.get().url();
        }
        return images.stream()
                .filter(img -> img.url() != null && !img.url().isBlank())
                .findFirst().map(LastFmResponse.Image::url).orElse("");
    }

    static String describeMissing(LastFmResponse response) {
        if (response.error() == null) return "Last.fm returned no recent tracks";
        String hint = response.error() == LastFmResponse.ERROR_PRO_REQUIRED
                ? " (the API key owner needs an active Last.fm Pro subscription)" : "";
        return "Last.fm error " + response.error() + hint;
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
    @Override
    public Mono<Void> refreshDashboardData(String username, String rawPeriod) {
        String period = normalizePeriod(rawPeriod);
        return fetchStaticDataFromApi(username, period)
                .doOnError(e -> recordStaticFailure(username, period, e))
                .then(getRecentTrack(username)
                        .flatMap(track -> getTrackPlayCount(username, track))
                        .doOnNext(track -> storeRecent(username, track))
                        .doOnError(e -> recordFailure(CacheConfig.LASTFM_RECENT, sourceHealth.isOwner(username), e))
                        .then())
                .onErrorResume(e -> {
                    log.warn("Erro ao atualizar LastFM Dashboard: {}", e.getMessage());
                    return Mono.empty();
                });
    }
}
