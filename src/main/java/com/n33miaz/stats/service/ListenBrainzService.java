package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.dto.ListenBrainzResponse;
import com.n33miaz.stats.dto.ListenBrainzResponse.Listen;
import com.n33miaz.stats.dto.ListenBrainzResponse.MbidMapping;
import com.n33miaz.stats.dto.ListenBrainzResponse.StatArtist;
import com.n33miaz.stats.dto.ListenBrainzResponse.StatReleaseGroup;
import com.n33miaz.stats.dto.ListenBrainzResponse.TrackMetadata;
import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import com.n33miaz.stats.service.LastFmService.TrackInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Music card fed by ListenBrainz, which needs no API key and can record Spotify plays.
 *
 * <p>The 7-day view is counted from the listens themselves, so it is a rolling window that does
 * not wait for the daily statistics job. Longer periods use the precomputed statistics.
 */
@Service
public class ListenBrainzService implements MusicSource {

    private static final int TOP_ITEMS = 3;
    private static final String KEY_PREFIX = "listenbrainz:";
    private static final Map<String, Integer> WINDOW_DAYS = Map.of("7day", 7);
    private static final Map<String, String> STATS_RANGES = Map.of(
            "overall", "all_time",
            "1month", "month",
            "3month", "quarter",
            "6month", "half_yearly",
            "12month", "year");
    private static final java.util.regex.Pattern UUID_PATTERN = java.util.regex.Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Set<String> KNOWN_PERIODS =
            Set.of("overall", "7day", "1month", "3month", "6month", "12month");
    private static final ListenBrainzResponse EMPTY =
            new ListenBrainzResponse(new ListenBrainzResponse.Payload(List.of(), List.of(), List.of()));

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private SourceHealthTracker sourceHealth = SourceHealthTracker.detached();

    private final WebClient webClient;
    private final Clock clock;
    private final ListenBrainzProperties properties;
    private final CoverImageLoader covers;

    /** Top artists and albums of one period, plus plays per track for the badge. */
    record Summary(List<SimpleItem> topArtists, List<SimpleItem> topAlbums, Map<String, Integer> trackPlays) {
    }

    public ListenBrainzService(WebClient.Builder webClientBuilder, Clock clock, ListenBrainzProperties properties) {
        this.clock = clock;
        this.properties = properties;
        this.webClient = webClientBuilder.clone()
                .baseUrl(properties.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, properties.userAgent())
                .build();
        Set<String> redirectHosts = properties.coverRedirectHosts().stream()
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.covers = new CoverImageLoader(webClient,
                () -> cacheManager == null ? null : cacheManager.getCache(CacheConfig.IMAGES),
                redirectHosts, properties.coverMaxRedirects());
    }

    /**
     * The ListenBrainz account is always the configured one: the card's {@code user} is a GitHub
     * name, and the same name on ListenBrainz may belong to someone else. Empty when unset.
     */
    String listener() {
        String configured = properties.user();
        return configured == null ? "" : configured.trim();
    }

    @Override
    public String profileUrl(String username) {
        String listener = listener();
        return listener.isEmpty() ? "https://listenbrainz.org/" : "https://listenbrainz.org/user/" + listener + "/";
    }

    @Override
    public Mono<MusicDashboardData> getDashboardData(String username, String rawPeriod) {
        String period = normalizePeriod(rawPeriod);
        String listener = listener();
        if (listener.isEmpty()) {
            return Mono.just(new MusicDashboardData(new TrackInfo("No Track", "Unknown", "",
                    CoverImageLoader.FALLBACK_BASE64, false, "—", 0), List.of(), List.of()));
        }
        return Mono.zip(getRecentWithFallback(username, listener), getCachedSummary(username, listener, period))
                .map(tuple -> new MusicDashboardData(withPlays(tuple.getT1(), tuple.getT2()),
                        tuple.getT2().topArtists(), tuple.getT2().topAlbums()));
    }

    @Override
    public Mono<Void> refreshDashboardData(String username, String rawPeriod) {
        String period = normalizePeriod(rawPeriod);
        String listener = listener();
        if (listener.isEmpty()) return Mono.empty();
        return fetchSummary(listener, period)
                .doOnNext(summary -> storeSummary(username, listener, period, summary))
                .doOnError(e -> recordSummaryFailure(username, period, e))
                .then(fetchRecent(listener)
                        .doOnNext(track -> storeRecent(username, listener, track))
                        .doOnError(e -> recordRecentFailure(username, e))
                        .then())
                .onErrorResume(e -> {
                    System.err.println("Erro ao atualizar ListenBrainz Dashboard: " + e.getMessage());
                    return Mono.empty();
                });
    }

    private static TrackInfo withPlays(TrackInfo track, Summary summary) {
        Integer plays = summary.trackPlays().get(trackKey(track.artist(), track.name()));
        if (plays == null) return track;
        return new TrackInfo(track.name(), track.artist(), track.album(), track.imageBase64(),
                track.isPlaying(), track.timeAgo(), plays);
    }

    // =========================================================
    // RECENT TRACK
    // =========================================================

    private Mono<TrackInfo> getRecentWithFallback(String username, String listener) {
        Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_RECENT);
        if (fresh != null) {
            TrackInfo cached = fresh.get(KEY_PREFIX + listener, TrackInfo.class);
            if (cached != null) return Mono.just(cached);
        }

        return fetchRecent(listener)
                .doOnNext(track -> storeRecent(username, listener, track))
                .timeout(properties.recentTimeout())
                .onErrorResume(err -> {
                    System.err.println("ListenBrainz recent track failed: " + err.getMessage()
                            + " — caindo para shadow cache");
                    recordRecentFailure(username, err);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_RECENT_FALLBACK);
                    if (shadow != null) {
                        TrackInfo stale = shadow.get(KEY_PREFIX + listener, TrackInfo.class);
                        if (stale != null) {
                            return Mono.just(new TrackInfo(stale.name(), stale.artist(), stale.album(),
                                    stale.imageBase64(), false, "Recently played", stale.userPlayCount()));
                        }
                    }
                    return Mono.just(new TrackInfo("No Track", "Unknown", "", CoverImageLoader.FALLBACK_BASE64,
                            false, "—", 0));
                });
    }

    private Mono<TrackInfo> fetchRecent(String listener) {
        return playingNow(listener).flatMap(now -> {
            Listen playing = firstListen(now);
            if (playing != null) return toTrack(listener, playing, true);
            return listens(listener, null, 1).flatMap(latest -> {
                Listen last = firstListen(latest);
                if (last == null) {
                    return Mono.just(new TrackInfo("No Track", "Unknown", "", CoverImageLoader.FALLBACK_BASE64,
                            false, "Never", 0));
                }
                return toTrack(listener, last, false);
            });
        });
    }

    private Mono<TrackInfo> toTrack(String listener, Listen listen, boolean playing) {
        TrackMetadata metadata = listen.trackMetadata();
        String name = orDefault(metadata.trackName(), "Unknown");
        String artist = orDefault(metadata.artistName(), "Unknown");
        String album = metadata.releaseName() == null ? "" : metadata.releaseName();
        String timeAgo = playing ? "Now Playing" : timeAgo(listen.listenedAt());
        return recentCover(listener, metadata)
                .map(image -> new TrackInfo(name, artist, album, image, playing, timeAgo, 0));
    }

    /**
     * Listens are linked to cover art only once ListenBrainz maps them, and the track playing now
     * never is; recent listens of the same album or artist supply the cover meanwhile.
     */
    private Mono<String> recentCover(String listener, TrackMetadata metadata) {
        String direct = coverUrl(metadata.mbidMapping());
        if (direct != null) return covers.load(direct);
        if (isBlank(metadata.artistName())) return Mono.just(CoverImageLoader.FALLBACK_BASE64);

        return listens(listener, null, properties.coverLookupListens())
                .map(page -> matchingCover(listensOf(page), metadata))
                .flatMap(url -> url.isEmpty() ? Mono.just(CoverImageLoader.FALLBACK_BASE64) : covers.load(url))
                .onErrorReturn(CoverImageLoader.FALLBACK_BASE64);
    }

    private String matchingCover(List<Listen> recent, TrackMetadata wanted) {
        String sameArtist = "";
        for (Listen listen : recent) {
            TrackMetadata other = listen.trackMetadata();
            if (other == null || !wanted.artistName().equalsIgnoreCase(orDefault(other.artistName(), ""))) continue;
            String url = coverUrl(other.mbidMapping());
            if (url == null) continue;
            boolean sameAlbum = !isBlank(wanted.releaseName())
                    && wanted.releaseName().equalsIgnoreCase(orDefault(other.releaseName(), ""));
            boolean sameTrack = isBlank(wanted.releaseName()) && !isBlank(wanted.trackName())
                    && wanted.trackName().equalsIgnoreCase(orDefault(other.trackName(), ""));
            if (sameAlbum || sameTrack) return url;
            if (sameArtist.isEmpty()) sameArtist = url;
        }
        return sameArtist;
    }

    private void storeRecent(String username, String listener, TrackInfo track) {
        Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_RECENT);
        Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_RECENT_FALLBACK);
        if (fresh != null) fresh.put(KEY_PREFIX + listener, track);
        if (shadow != null) shadow.put(KEY_PREFIX + listener, track);
        if (sourceHealth.isOwner(username)) sourceHealth.success(CacheConfig.LASTFM_RECENT);
    }

    private void recordRecentFailure(String username, Throwable error) {
        if (sourceHealth.isOwner(username)) sourceHealth.failure(CacheConfig.LASTFM_RECENT, error);
    }

    // =========================================================
    // TOP ARTISTS + TOP ALBUMS
    // =========================================================

    private Mono<Summary> getCachedSummary(String username, String listener, String period) {
        String key = summaryKey(listener, period);
        Cache cache = cacheManager.getCache(CacheConfig.LASTFM_STATIC);
        if (cache != null) {
            Summary cached = cache.get(key, Summary.class);
            if (cached != null) return Mono.just(cached);
        }

        return fetchSummary(listener, period)
                .doOnNext(summary -> storeSummary(username, listener, period, summary))
                .timeout(properties.summaryTimeout())
                .onErrorResume(err -> {
                    System.err.println("ListenBrainz top lists failed: " + err.getMessage()
                            + " — caindo para shadow cache");
                    recordSummaryFailure(username, period, err);
                    Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_STATIC_FALLBACK);
                    if (shadow != null) {
                        Summary stale = shadow.get(key, Summary.class);
                        if (stale != null) return Mono.just(stale);
                    }
                    return Mono.just(new Summary(List.of(), List.of(), Map.of()));
                });
    }

    private void storeSummary(String username, String listener, String period, Summary summary) {
        String key = summaryKey(listener, period);
        Cache fresh = cacheManager.getCache(CacheConfig.LASTFM_STATIC);
        Cache shadow = cacheManager.getCache(CacheConfig.LASTFM_STATIC_FALLBACK);
        if (fresh != null) fresh.put(key, summary);
        if (shadow != null) shadow.put(key, summary);
        if (isTrackedSummary(username, period)) {
            sourceHealth.success(CacheConfig.LASTFM_STATIC, username + "_" + period);
        }
    }

    private void recordSummaryFailure(String username, String period, Throwable error) {
        if (isTrackedSummary(username, period)) {
            sourceHealth.failure(CacheConfig.LASTFM_STATIC, username + "_" + period, error);
        }
    }

    private boolean isTrackedSummary(String username, String period) {
        return sourceHealth.isOwner(username) && KNOWN_PERIODS.contains(period);
    }

    /** Unknown periods use the 7-day window, so they must also share its cache entry. */
    private static String normalizePeriod(String period) {
        return period != null && KNOWN_PERIODS.contains(period) ? period : "7day";
    }

    private static String summaryKey(String listener, String period) {
        return KEY_PREFIX + listener + "_" + period;
    }

    private Mono<Summary> fetchSummary(String listener, String period) {
        String range = STATS_RANGES.get(period);
        if (range != null) return fetchStatsSummary(listener, range);
        int days = WINDOW_DAYS.getOrDefault(period, 7);
        Instant from = clock.instant().minus(Duration.ofDays(days));
        return windowListens(listener, from.getEpochSecond()).flatMap(this::summarize);
    }

    /** Pages back from now until the window starts, with at most {@code maxPages} calls. */
    private Mono<List<Listen>> windowListens(String listener, long fromTs) {
        int pageSize = properties.pageSize();
        return listens(listener, null, pageSize)
                .expand(page -> {
                    List<Listen> found = listensOf(page);
                    if (found.size() < pageSize) return Mono.empty();
                    Long oldest = found.get(found.size() - 1).listenedAt();
                    if (oldest == null || oldest < fromTs) return Mono.empty();
                    return listens(listener, oldest, pageSize);
                })
                .take(Math.max(1, properties.maxPages()))
                .concatMapIterable(ListenBrainzService::listensOf)
                .filter(listen -> listen.listenedAt() != null && listen.listenedAt() >= fromTs)
                .collectList();
    }

    private static final class Tally {
        final String title;
        final String subtitle;
        int count;
        private final Map<String, Integer> coverVotes = new LinkedHashMap<>();

        Tally(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }

        void add(String coverUrl) {
            count++;
            if (coverUrl != null) coverVotes.merge(coverUrl, 1, Integer::sum);
        }

        /** Cover heard most often; the most recent one wins a tie. */
        String cover() {
            String best = null;
            int votes = 0;
            for (var entry : coverVotes.entrySet()) {
                if (entry.getValue() > votes) {
                    best = entry.getKey();
                    votes = entry.getValue();
                }
            }
            return best;
        }
    }

    private Mono<Summary> summarize(List<Listen> listens) {
        Map<String, Tally> artists = new LinkedHashMap<>();
        Map<String, Tally> albums = new LinkedHashMap<>();
        Map<String, Integer> trackPlays = new HashMap<>();
        for (Listen listen : listens) {
            TrackMetadata metadata = listen.trackMetadata();
            if (metadata == null || isBlank(metadata.artistName())) continue;
            String artist = metadata.artistName();
            String cover = coverUrl(metadata.mbidMapping());
            artists.computeIfAbsent(artist.toLowerCase(Locale.ROOT), k -> new Tally(artist, null)).add(cover);
            if (!isBlank(metadata.releaseName())) {
                String key = metadata.releaseName().toLowerCase(Locale.ROOT) + '\u0000' + artist.toLowerCase(Locale.ROOT);
                albums.computeIfAbsent(key, k -> new Tally(metadata.releaseName(), artist)).add(cover);
            }
            if (!isBlank(metadata.trackName())) {
                trackPlays.merge(trackKey(artist, metadata.trackName()), 1, Integer::sum);
            }
        }

        Mono<List<SimpleItem>> topArtists = Flux.fromIterable(top(artists.values()))
                .concatMap(tally -> image(tally.cover())
                        .map(image -> new SimpleItem(tally.title, tally.count + " plays", image)))
                .collectList();
        Mono<List<SimpleItem>> topAlbums = Flux.fromIterable(top(albums.values()))
                .concatMap(tally -> image(tally.cover())
                        .map(image -> new SimpleItem(tally.title, tally.subtitle, image, tally.count + " plays")))
                .collectList();
        return topArtists.zipWith(topAlbums)
                .map(tuple -> new Summary(tuple.getT1(), tuple.getT2(), Map.copyOf(trackPlays)));
    }

    private static List<Tally> top(java.util.Collection<Tally> tallies) {
        List<Tally> sorted = new ArrayList<>(tallies);
        sorted.sort(Comparator.comparingInt((Tally tally) -> tally.count).reversed());
        return sorted.subList(0, Math.min(TOP_ITEMS, sorted.size()));
    }

    private Mono<Summary> fetchStatsSummary(String listener, String range) {
        Mono<ListenBrainzResponse> artistsMono = stats(listener, "artists", range, TOP_ITEMS);
        Mono<ListenBrainzResponse> groupsMono = stats(listener, "release-groups", range,
                Math.max(TOP_ITEMS, properties.statsReleaseGroups()));
        return Mono.zip(artistsMono, groupsMono).flatMap(tuple -> {
            List<StatArtist> artists = orEmpty(tuple.getT1().payload().artists());
            List<StatReleaseGroup> groups = orEmpty(tuple.getT2().payload().releaseGroups());

            Mono<List<SimpleItem>> topArtists = Flux.fromIterable(artists.subList(0, Math.min(TOP_ITEMS, artists.size())))
                    .concatMap(artist -> image(artistCover(groups, artist.artistName()))
                            .map(image -> new SimpleItem(artist.artistName(),
                                    count(artist.listenCount()) + " plays", image)))
                    .collectList();
            Mono<List<SimpleItem>> topAlbums = Flux.fromIterable(groups.subList(0, Math.min(TOP_ITEMS, groups.size())))
                    .concatMap(group -> image(coverUrl(group.caaReleaseMbid(), group.caaId()))
                            .map(image -> new SimpleItem(group.releaseGroupName(), group.artistName(), image,
                                    count(group.listenCount()) + " plays")))
                    .collectList();
            return topArtists.zipWith(topAlbums)
                    .map(lists -> new Summary(lists.getT1(), lists.getT2(), Map.of()));
        });
    }

    private String artistCover(List<StatReleaseGroup> groups, String artistName) {
        if (artistName == null) return null;
        for (StatReleaseGroup group : groups) {
            String url = coverUrl(group.caaReleaseMbid(), group.caaId());
            if (url != null && artistName.equalsIgnoreCase(orDefault(group.artistName(), ""))) return url;
        }
        return null;
    }

    // =========================================================
    // HTTP
    // =========================================================

    private Mono<ListenBrainzResponse> playingNow(String listener) {
        return webClient.get()
                .uri("/1/user/{user}/playing-now", listener)
                .retrieve()
                .bodyToMono(ListenBrainzResponse.class)
                .defaultIfEmpty(EMPTY)
                .flatMap(ListenBrainzService::requirePayload);
    }

    private Mono<ListenBrainzResponse> listens(String listener, Long maxTs, int count) {
        return webClient.get()
                .uri(builder -> {
                    builder.path("/1/user/{user}/listens").queryParam("count", count);
                    if (maxTs != null) builder.queryParam("max_ts", maxTs);
                    return builder.build(listener);
                })
                .retrieve()
                .bodyToMono(ListenBrainzResponse.class)
                .defaultIfEmpty(EMPTY)
                .flatMap(ListenBrainzService::requirePayload);
    }

    /** Statistics not computed yet come back as 204, which counts as an empty list rather than a failure. */
    private Mono<ListenBrainzResponse> stats(String listener, String kind, String range, int count) {
        return webClient.get()
                .uri(builder -> builder.path("/1/stats/user/{user}/" + kind)
                        .queryParam("range", range)
                        .queryParam("count", count)
                        .build(listener))
                .retrieve()
                .bodyToMono(ListenBrainzResponse.class)
                .defaultIfEmpty(EMPTY)
                .flatMap(ListenBrainzService::requirePayload);
    }

    private static Mono<ListenBrainzResponse> requirePayload(ListenBrainzResponse response) {
        if (response.payload() == null) {
            return Mono.error(new IllegalStateException("ListenBrainz returned no payload"));
        }
        return Mono.just(response);
    }

    private Mono<String> image(String url) {
        return url == null ? Mono.just(CoverImageLoader.FALLBACK_BASE64) : covers.load(url);
    }

    // =========================================================
    // UTILS
    // =========================================================

    private static List<Listen> listensOf(ListenBrainzResponse response) {
        return response.payload() == null ? List.of() : orEmpty(response.payload().listens());
    }

    private static Listen firstListen(ListenBrainzResponse response) {
        return listensOf(response).stream()
                .filter(listen -> listen.trackMetadata() != null)
                .findFirst().orElse(null);
    }

    private static boolean isUuid(String value) {
        return UUID_PATTERN.matcher(value).matches();
    }

    private String coverUrl(MbidMapping mapping) {
        return mapping == null ? null : coverUrl(mapping.caaReleaseMbid(), mapping.caaId());
    }

    private String coverUrl(String releaseMbid, Long caaId) {
        if (isBlank(releaseMbid) || caaId == null || !isUuid(releaseMbid)) return null;
        return properties.coverBaseUrl() + "/release/" + releaseMbid + "/" + caaId + "-" + properties.coverSize()
                + ".jpg";
    }

    static String trackKey(String artist, String track) {
        return orDefault(artist, "").toLowerCase(Locale.ROOT) + '\u0000' + orDefault(track, "").toLowerCase(Locale.ROOT);
    }

    private String timeAgo(Long listenedAt) {
        if (listenedAt == null) return "";
        Duration diff = Duration.between(Instant.ofEpochSecond(listenedAt), clock.instant());
        if (diff.toMinutes() < 1) return "Just now";
        if (diff.toMinutes() < 60) return diff.toMinutes() + " mins ago";
        if (diff.toHours() < 24) return diff.toHours() + " hours ago";
        return diff.toDays() + " days ago";
    }

    private static int count(Integer value) {
        return value == null ? 0 : value;
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String orDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value;
    }
}
