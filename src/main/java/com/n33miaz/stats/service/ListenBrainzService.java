package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import com.n33miaz.stats.dto.ListenBrainzResponse;
import com.n33miaz.stats.dto.ListenBrainzResponse.Listen;
import com.n33miaz.stats.dto.ListenBrainzResponse.MbidMapping;
import com.n33miaz.stats.dto.ListenBrainzResponse.StatArtist;
import com.n33miaz.stats.dto.ListenBrainzResponse.StatReleaseGroup;
import com.n33miaz.stats.dto.ListenBrainzResponse.TrackMetadata;
import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import com.n33miaz.stats.service.LastFmService.TrackInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.HashSet;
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

    private static final Logger log = LoggerFactory.getLogger(ListenBrainzService.class);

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

    private final UsageGuard guard;

    public ListenBrainzService(WebClient.Builder webClientBuilder, Clock clock, ListenBrainzProperties properties) {
        this(webClientBuilder, clock, properties, null, null);
    }

    @Autowired
    public ListenBrainzService(WebClient.Builder webClientBuilder, Clock clock, ListenBrainzProperties properties,
            UpstreamBudget budget, UsageGuard guard) {
        this.guard = guard;
        this.clock = clock;
        this.properties = properties;
        WebClient.Builder builder = webClientBuilder.clone()
                .baseUrl(properties.baseUrl())
                .defaultHeader(HttpHeaders.USER_AGENT, properties.userAgent());
        if (budget != null) {
            builder.filter(budget.meter(UpstreamBudget.Provider.LISTENBRAINZ, properties.baseUrl()));
        }
        this.webClient = builder.build();
        Set<String> redirectHosts = properties.coverRedirectHosts().stream()
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        this.covers = new CoverImageLoader(webClient,
                () -> cacheManager == null ? null : cacheManager.getCache(CacheConfig.IMAGES),
                redirectHosts, properties.coverMaxRedirects(), properties.jpegQuality(),
                properties.coverMaxAttempts());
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
            if (sourceHealth.isOwner(username)) {
                sourceHealth.failure(CacheConfig.LASTFM_RECENT, username,
                        new IllegalStateException("LISTENBRAINZ_USER not configured"));
            }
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
        if (listener.isEmpty()) {
            if (sourceHealth.isOwner(username)) {
                sourceHealth.failure(CacheConfig.LASTFM_RECENT, username,
                        new IllegalStateException("LISTENBRAINZ_USER not configured"));
            }
            return Mono.empty();
        }
        return fetchSummary(listener, period)
                .doOnNext(summary -> storeSummary(username, listener, period, summary))
                .doOnError(e -> recordSummaryFailure(username, period, e))
                .then(fetchRecent(listener)
                        .doOnNext(track -> storeRecent(username, listener, track))
                        .doOnError(e -> recordRecentFailure(username, e))
                        .then())
                .onErrorResume(e -> {
                    log.warn("Erro ao atualizar ListenBrainz Dashboard: {}", e.getMessage());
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

        return UsageGuard.gate(guard, UpstreamBudget.Provider.LISTENBRAINZ, fetchRecent(listener))
                .doOnNext(track -> storeRecent(username, listener, track))
                .timeout(properties.recentTimeout())
                .onErrorResume(err -> {
                    log.warn("ListenBrainz recent track failed: {} — caindo para shadow cache",
                            err.getMessage());
                    if (!UsageGuard.skipped(err)) recordRecentFailure(username, err);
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
        String direct = lastPlayedUrl(metadata.mbidMapping());
        if (direct != null) return lastPlayedImage(direct);
        if (isBlank(metadata.artistName())) return Mono.just(CoverImageLoader.FALLBACK_BASE64);

        return listens(listener, null, properties.coverLookupListens())
                .map(page -> matchingCover(listensOf(page), metadata))
                .flatMap(url -> url.isEmpty() ? Mono.just(CoverImageLoader.FALLBACK_BASE64) : lastPlayedImage(url))
                .onErrorReturn(UsageGuard::notSkipped, CoverImageLoader.FALLBACK_BASE64);
    }

    private String matchingCover(List<Listen> recent, TrackMetadata wanted) {
        String sameArtist = "";
        for (Listen listen : recent) {
            TrackMetadata other = listen.trackMetadata();
            if (other == null || !wanted.artistName().equalsIgnoreCase(orDefault(other.artistName(), ""))) continue;
            String url = lastPlayedUrl(other.mbidMapping());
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

        return UsageGuard.gate(guard, UpstreamBudget.Provider.LISTENBRAINZ, fetchSummary(listener, period))
                .doOnNext(summary -> storeSummary(username, listener, period, summary))
                .timeout(properties.summaryTimeout())
                .onErrorResume(err -> {
                    log.warn("ListenBrainz top lists failed: {} — caindo para shadow cache", err.getMessage());
                    if (!UsageGuard.skipped(err)) recordSummaryFailure(username, period, err);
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

    /**
     * Pages back from now until the window starts, with at most {@code maxPages} calls.
     * ListenBrainz treats {@code max_ts} as exclusive, so the next page is requested with
     * {@code oldest + 1} to keep listens that share the boundary second; the overlap is
     * removed afterwards. A page made of a single timestamp cannot move the cursor that way,
     * so it falls back to {@code oldest} (listens left on that second are not reachable).
     */
    private Mono<List<Listen>> windowListens(String listener, long fromTs) {
        int pageSize = properties.pageSize();
        int maxPages = Math.max(1, properties.maxPages());
        return listens(listener, null, pageSize)
                .expand(page -> {
                    List<Listen> found = listensOf(page);
                    if (found.size() < pageSize) return Mono.empty();
                    Long oldest = found.get(found.size() - 1).listenedAt();
                    if (oldest == null || oldest < fromTs) return Mono.empty();
                    boolean singleSecond = oldest.equals(found.get(0).listenedAt());
                    if (singleSecond) {
                        log.warn("ListenBrainz page of {} listens shares one timestamp ({}); "
                                + "listens beyond it on that second cannot be fetched", pageSize, oldest);
                    }
                    return listens(listener, singleSecond ? oldest : oldest + 1, pageSize);
                })
                .take(maxPages)
                .collectList()
                .map(pages -> mergePages(pages, pageSize, maxPages, fromTs))
                .map(all -> all.stream()
                        .filter(listen -> listen.listenedAt() != null && listen.listenedAt() >= fromTs)
                        .toList());
    }

    private List<Listen> mergePages(List<ListenBrainzResponse> pages, int pageSize, int maxPages, long fromTs) {
        List<Listen> merged = new ArrayList<>();
        Set<String> boundary = new HashSet<>();
        Long boundaryTs = null;
        for (ListenBrainzResponse page : pages) {
            List<Listen> found = listensOf(page);
            for (Listen listen : found) {
                if (boundaryTs != null && boundaryTs.equals(listen.listenedAt())
                        && boundary.contains(listenKey(listen))) {
                    continue;
                }
                merged.add(listen);
            }
            if (!found.isEmpty()) {
                boundaryTs = found.get(found.size() - 1).listenedAt();
                boundary = new HashSet<>();
                for (Listen listen : found) {
                    if (boundaryTs != null && boundaryTs.equals(listen.listenedAt())) boundary.add(listenKey(listen));
                }
            }
        }
        if (pages.size() >= maxPages) {
            List<Listen> last = listensOf(pages.get(pages.size() - 1));
            Long oldest = last.isEmpty() ? null : last.get(last.size() - 1).listenedAt();
            if (last.size() >= pageSize && oldest != null && oldest >= fromTs) {
                log.warn("ListenBrainz 7-day window reached the maxPages limit ({}); "
                        + "results may be incomplete for heavy listeners", maxPages);
            }
        }
        return merged;
    }

    private static String listenKey(Listen listen) {
        TrackMetadata meta = listen.trackMetadata();
        return meta == null ? "" : orDefault(meta.artistName(), "") + "\u0000" + orDefault(meta.trackName(), "")
                + "\u0000" + orDefault(meta.releaseName(), "");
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

        /** Covers heard for this entry, most often first; the earliest wins a tie. */
        List<String> rankedCovers() {
            return coverVotes.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .map(Map.Entry::getKey)
                    .toList();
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
            String cover = listCoverUrl(metadata.mbidMapping());
            artists.computeIfAbsent(artist.toLowerCase(Locale.ROOT), k -> new Tally(artist, null)).add(cover);
            if (!isBlank(metadata.releaseName())) {
                String key = metadata.releaseName().toLowerCase(Locale.ROOT) + '\u0000' + artist.toLowerCase(Locale.ROOT);
                albums.computeIfAbsent(key, k -> new Tally(metadata.releaseName(), artist)).add(cover);
            }
            if (!isBlank(metadata.trackName())) {
                trackPlays.merge(trackKey(artist, metadata.trackName()), 1, Integer::sum);
            }
        }

        List<CoverImageLoader.AlbumPick> albumPicks = top(albums.values()).stream()
                .map(tally -> new CoverImageLoader.AlbumPick(tally.title, tally.subtitle, tally.count + " plays",
                        tally.rankedCovers(), Mono.just(List.of())))
                .toList();
        List<CoverImageLoader.ArtistPick> artistPicks = top(artists.values()).stream()
                .map(tally -> new CoverImageLoader.ArtistPick(tally.title, tally.count + " plays", tally.rankedCovers(),
                        Mono.just(List.of())))
                .toList();
        return covers.resolveLists(albumPicks, artistPicks, properties.listCoverSize())
                .map(lists -> new Summary(lists.artists(), lists.albums(), Map.copyOf(trackPlays)));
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

            Mono<List<Listen>> recent = listens(listener, null, properties.coverLookupListens())
                    .map(ListenBrainzService::listensOf)
                    .onErrorReturn(UsageGuard::notSkipped, List.of())
                    .cache();
            List<CoverImageLoader.AlbumPick> albumPicks = groups.subList(0, Math.min(TOP_ITEMS, groups.size())).stream()
                    .map(group -> new CoverImageLoader.AlbumPick(group.releaseGroupName(), group.artistName(),
                            count(group.listenCount()) + " plays",
                            listOfNullable(coverUrl(group.caaReleaseMbid(), group.caaId())),
                            recent.map(found -> albumCovers(found, group.releaseGroupName(), group.artistName()))))
                    .toList();
            List<CoverImageLoader.ArtistPick> artistPicks = artists.subList(0, Math.min(TOP_ITEMS, artists.size())).stream()
                    .map(artist -> new CoverImageLoader.ArtistPick(artist.artistName(), count(artist.listenCount()) + " plays",
                            artistCovers(groups, artist.artistName()),
                            recent.map(found -> recentArtistCovers(found, artist.artistName()))))
                    .toList();
            return covers.resolveLists(albumPicks, artistPicks, properties.listCoverSize())
                    .map(lists -> new Summary(lists.artists(), lists.albums(), Map.of()));
        });
    }

    private static List<String> listOfNullable(String value) {
        return value == null ? List.of() : List.of(value);
    }

    /** Every cover the user's release groups of this artist have, best listened first. */
    private List<String> artistCovers(List<StatReleaseGroup> groups, String artistName) {
        if (artistName == null) return List.of();
        return groups.stream()
                .filter(group -> artistName.equalsIgnoreCase(orDefault(group.artistName(), "")))
                .map(group -> coverUrl(group.caaReleaseMbid(), group.caaId()))
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
    }

    private List<String> recentArtistCovers(List<Listen> recent, String artistName) {
        if (isBlank(artistName)) return List.of();
        return rankedCovers(recent, metadata -> artistName.equalsIgnoreCase(orDefault(metadata.artistName(), "")));
    }

    /** Other releases of the same album heard in recent listens. */
    private List<String> albumCovers(List<Listen> recent, String album, String artistName) {
        if (isBlank(album)) return List.of();
        return rankedCovers(recent, metadata -> album.equalsIgnoreCase(orDefault(metadata.releaseName(), ""))
                && (isBlank(artistName) || artistName.equalsIgnoreCase(orDefault(metadata.artistName(), ""))));
    }

    private List<String> rankedCovers(List<Listen> recent, java.util.function.Predicate<TrackMetadata> matches) {
        Tally votes = new Tally("", null);
        for (Listen listen : recent) {
            TrackMetadata metadata = listen.trackMetadata();
            if (metadata != null && matches.test(metadata)) votes.add(listCoverUrl(metadata.mbidMapping()));
        }
        return votes.rankedCovers();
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

    private Mono<String> lastPlayedImage(String url) {
        return covers.load(url, properties.lastPlayedCoverSize());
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

    private String lastPlayedUrl(MbidMapping mapping) {
        return mapping == null ? null
                : coverUrl(mapping.caaReleaseMbid(), mapping.caaId(), properties.lastPlayedCoverSource());
    }

    private String listCoverUrl(MbidMapping mapping) {
        return mapping == null ? null : coverUrl(mapping.caaReleaseMbid(), mapping.caaId());
    }

    private String coverUrl(String releaseMbid, Long caaId) {
        return coverUrl(releaseMbid, caaId, properties.coverSize());
    }

    private String coverUrl(String releaseMbid, Long caaId, int size) {
        if (isBlank(releaseMbid) || caaId == null || !isUuid(releaseMbid)) return null;
        return properties.coverBaseUrl() + "/release/" + releaseMbid + "/" + caaId + "-" + size + ".jpg";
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
