package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.config.WakaTimeOAuthProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import com.n33miaz.stats.limit.UsageLimitProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/** A guest request that loses the upstream budget halfway must not cache what it got so far. */
@ExtendWith(OutputCaptureExtension.class)
class GuestRefusalCacheTest {

    private static final String GUEST = "guest-demo";
    private static final String LISTENER = "fixture-listener";
    private static final String LISTENER_KEY = "listenbrainz:" + LISTENER;
    private static final String API = "https://api.example.test/";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    private final CacheManager caches = MusicFixtures.cacheManager();
    private final List<URI> requests = new CopyOnWriteArrayList<>();

    private UpstreamBudget budget;
    private UsageGuard guard;

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedListenBrainzCoverLookupDoesNotCacheTheTopLists(boolean hasBackup) {
        allowGuestCalls(UpstreamBudget.Provider.LISTENBRAINZ, 2);
        String summaryKey = LISTENER_KEY + "_1month";
        Cache backup = cache(CacheConfig.LASTFM_STATIC_FALLBACK);
        Object previousSummary = hasBackup ? emptySummary() : null;
        if (hasBackup) {
            backup.put(summaryKey, previousSummary);
        }
        cache(CacheConfig.LASTFM_RECENT).put(LISTENER_KEY,
                new LastFmService.TrackInfo("Song", "Artist", "", "image", false, "now", 1));
        ListenBrainzService service = listenBrainz(url -> url.getPath().endsWith("/artists")
                ? "{\"payload\":{\"artists\":[{\"artist_name\":\"Artist\",\"listen_count\":3}]}}"
                : "{\"payload\":{\"release_groups\":[]}}");

        service.getDashboardData(GUEST, "1month").block();

        assertThat(requests).hasSize(2);
        assertThat(backup.get(summaryKey, Object.class)).isSameAs(previousSummary);
        assertEmpty(CacheConfig.LASTFM_STATIC);
    }

    @Test
    void refusedListenBrainzTrackCoverDoesNotCacheTheTrack() {
        allowGuestCalls(UpstreamBudget.Provider.LISTENBRAINZ, 1);
        ListenBrainzService service = listenBrainz(url -> """
                {"payload":{"listens":[{"track_metadata":{"artist_name":"Artist","track_name":"Song"}}]}}
                """);
        cache(CacheConfig.LASTFM_STATIC).put(LISTENER_KEY + "_7day", emptySummary());

        service.getDashboardData(GUEST, "7day").block();

        assertThat(requests).hasSize(1);
        assertEmpty(CacheConfig.LASTFM_RECENT, CacheConfig.LASTFM_RECENT_FALLBACK);
    }

    @Test
    void refusedLastFmPlayCountDoesNotCacheTheTrack() {
        allowGuestCalls(UpstreamBudget.Provider.LASTFM, 1);
        cache(CacheConfig.LASTFM_STATIC).put(GUEST + "_7day",
                new LastFmService.StaticDashboardData(List.of(), List.of()));
        LastFmService service = lastFm(url -> recentTrack(MusicFixtures.lastFmImage("one")));

        service.getDashboardData(GUEST, "7day").block();

        assertThat(requests).hasSize(1);
        String imageKey = "https://" + MusicFixtures.COVER_HOST + "/one@" + CoverImageLoader.DEFAULT_LAST_PLAYED_SIZE;
        assertThat(cache(CacheConfig.IMAGES).get(imageKey, String.class)).startsWith("data:image/");
        assertEmpty(CacheConfig.LASTFM_RECENT, CacheConfig.LASTFM_RECENT_FALLBACK);
    }

    @Test
    void refusedLastFmTrackCoverLookupDoesNotCacheTheTrack() {
        allowGuestCalls(UpstreamBudget.Provider.LASTFM, 1);
        cache(CacheConfig.LASTFM_STATIC).put(GUEST + "_7day",
                new LastFmService.StaticDashboardData(List.of(), List.of()));
        LastFmService service = lastFm(url -> recentTrack("[]"));

        service.getDashboardData(GUEST, "7day").block();

        assertThat(requests).hasSize(1);
        assertEmpty(CacheConfig.LASTFM_RECENT, CacheConfig.LASTFM_RECENT_FALLBACK);
    }

    @Test
    void refusedLastFmArtistImagesDoNotCacheTheTopLists() {
        allowGuestCalls(UpstreamBudget.Provider.LASTFM, 2);
        cache(CacheConfig.LASTFM_RECENT).put(GUEST,
                new LastFmService.TrackInfo("Song", "Artist", "", "image", false, "now", 1));
        LastFmService service = lastFm(url -> url.getQuery().contains("user.gettopartists")
                ? "{\"topartists\":{\"artist\":[{\"name\":\"Artist\",\"playcount\":\"3\",\"image\":[]}]}}"
                : "{\"topalbums\":{\"album\":[]}}");

        service.getDashboardData(GUEST, "7day").block();

        assertThat(requests).hasSize(2);
        assertEmpty(CacheConfig.LASTFM_STATIC, CacheConfig.LASTFM_STATIC_FALLBACK);
    }

    @Test
    void refusedWakaTimeOAuthCallIsNotReportedAsAFailure(CapturedOutput output) {
        allowGuestCalls(UpstreamBudget.Provider.WAKATIME, 1);
        WakaTimeOAuthProperties oauth = new WakaTimeOAuthProperties();
        oauth.setAccessToken("fixture-token");
        WakaTimeService service = new WakaTimeService(client(url -> "{\"data\":{\"text\":\"1 hr\",\"languages\":[]}}"),
                API, CLOCK, budget, guard);
        ReflectionTestUtils.setField(service, "apiKey", "fixture-key");
        ReflectionTestUtils.setField(service, "basicTimeout", Duration.ofSeconds(8));
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        ReflectionTestUtils.setField(service, "tokenProvider",
                new WakaTimeTokenProvider(oauth, WebClient.builder(), CLOCK));

        Mono.zip(service.getAllTimeStats(GUEST), service.getWeeklyStats(GUEST)).block();

        assertThat(requests).hasSize(1);
        assertEmpty(CacheConfig.WAKATIME_STATS, CacheConfig.WAKATIME_STATS_FALLBACK);
        assertThat(output).doesNotContain("WakaTime OAuth request failed");
    }

    /** Binds a guest request with room for exactly {@code calls} calls to {@code provider}. */
    private void allowGuestCalls(UpstreamBudget.Provider provider, int calls) {
        UsageLimitProperties limits = new UsageLimitProperties(30, 60, 0.5, Map.of(provider, calls * 2),
                "X-Forwarded-For", 100, false);
        budget = new UpstreamBudget(limits, CLOCK);
        guard = new UsageGuard(new AllowedUsers("owner-demo," + GUEST, "", 10), budget, limits, CLOCK);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/music");
        request.addParameter("username", GUEST);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private WebClient.Builder client(Function<URI, String> api) {
        return WebClient.builder().exchangeFunction(request -> {
            URI url = request.url();
            if (MusicFixtures.COVER_HOST.equals(url.getHost())) {
                return Mono.just(MusicFixtures.png(url.getPath().substring(1)));
            }
            requests.add(url);
            return Mono.just(MusicFixtures.json(api.apply(url)));
        });
    }

    private ListenBrainzService listenBrainz(Function<URI, String> api) {
        ListenBrainzProperties properties = new ListenBrainzProperties(API, LISTENER, "github-stats-api/1.0", 1000, 5,
                100, "https://" + MusicFixtures.COVER_HOST, 250, List.of(MusicFixtures.COVER_HOST), 3, 100,
                Duration.ofSeconds(10), Duration.ofSeconds(20), 500, 220, 64, 0.85f, 8);
        ListenBrainzService service = new ListenBrainzService(client(api), CLOCK, properties, budget, guard);
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        ReflectionTestUtils.setField(service, "sourceHealth", SourceHealthTracker.detached());
        return service;
    }

    private LastFmService lastFm(Function<URI, String> api) {
        LastFmService service = new LastFmService(client(api), API, budget, guard);
        ReflectionTestUtils.setField(service, "apiKey", "fixture-key");
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        return service;
    }

    private static String recentTrack(String images) {
        return """
                {"recenttracks":{"track":[{"name":"Song","artist":{"#text":"Artist"},"image":%s}]}}
                """.formatted(images);
    }

    /** The summary record is private, so it is built by reflection to keep the top lists cached. */
    private static Object emptySummary() {
        try {
            var constructor = Class.forName(ListenBrainzService.class.getName() + "$Summary")
                    .getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            return constructor.newInstance(List.of(), List.of(), Map.of());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private Cache cache(String name) {
        return caches.getCache(name);
    }

    private void assertEmpty(String... names) {
        for (String name : names) {
            var entries = (com.github.benmanes.caffeine.cache.Cache<?, ?>) cache(name).getNativeCache();
            assertThat(entries.asMap()).as(name).isEmpty();
        }
    }
}
