package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** ListenBrainz answers recorded in the shape of the public API (fictional listener and music). */
class ListenBrainzServiceTest {

    private static final String LISTENER = "fixture-listener";
    private static final Instant NOW = Instant.ofEpochSecond(1764990000L + 7200);

    private final List<URI> requests = new CopyOnWriteArrayList<>();

    private static String recorded(String name) {
        try {
            return new String(new ClassPathResource("listenbrainz/" + name).getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ClientResponse noContent() {
        return ClientResponse.create(HttpStatus.NO_CONTENT).build();
    }

    private ListenBrainzService service(String user, Function<URI, ClientResponse> api) {
        return service(user, api, SourceHealthTracker.detached());
    }

    private ListenBrainzService service(String user, Function<URI, ClientResponse> api, SourceHealthTracker health) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            URI url = request.url();
            if (MusicFixtures.COVER_HOST.equals(url.getHost())) {
                return Mono.just(MusicFixtures.png(MusicFixtures.coverKey(url.getPath().split("/")[2])));
            }
            requests.add(url);
            return Mono.just(api.apply(url));
        });
        ListenBrainzProperties properties = new ListenBrainzProperties("https://api.listenbrainz.example.test", user,
                "github-stats-api/1.0", 1000, 5, 100, "https://" + MusicFixtures.COVER_HOST, 250,
                List.of(MusicFixtures.COVER_HOST), 3, 100, Duration.ofSeconds(10), Duration.ofSeconds(20),
                500, 220, 64, 0.85f, 8);
        ListenBrainzService service = new ListenBrainzService(builder, Clock.fixed(NOW, ZoneOffset.UTC), properties);
        ReflectionTestUtils.setField(service, "cacheManager", MusicFixtures.cacheManager());
        ReflectionTestUtils.setField(service, "sourceHealth", health);
        return service;
    }

    /** An empty file name answers 204 No Content, as ListenBrainz does for statistics not computed yet. */
    private static ClientResponse byPath(URI url, Map<String, String> files) {
        for (var entry : files.entrySet()) {
            if (url.getPath().endsWith(entry.getKey())) {
                return entry.getValue().isEmpty() ? noContent() : MusicFixtures.json(recorded(entry.getValue()));
            }
        }
        throw new AssertionError("Unexpected ListenBrainz request: " + url);
    }

    @Test
    void withoutConfiguredListenerNothingIsRequestedAndTheCardIsEmpty() {
        ListenBrainzService service = service("  ", url -> {
            throw new AssertionError("No request expected: " + url);
        });

        MusicDashboardData data = service.getDashboardData("someone-on-github", "7day").block();

        assertThat(data.currentTrack().name()).isEqualTo("No Track");
        assertThat(data.topArtists()).isEmpty();
        assertThat(data.topAlbums()).isEmpty();
        assertThat(service.profileUrl("someone-on-github")).isEqualTo("https://listenbrainz.org/");
        assertThat(requests).isEmpty();
    }

    @Test
    void readsTheConfiguredListenerNotTheCardUser() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url,
                Map.of("/playing-now", "playing-now-empty.json", "/listens", "listens.json")));

        service.getDashboardData("github-name", "7day").block();

        assertThat(requests).isNotEmpty().allSatisfy(url ->
                assertThat(url.getPath()).startsWith("/1/user/" + LISTENER + "/"));
        assertThat(service.profileUrl("github-name")).isEqualTo("https://listenbrainz.org/user/" + LISTENER + "/");
    }

    @Test
    void lastListenShowsTimeAgoCoverAndSevenDayPlays() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url,
                Map.of("/playing-now", "playing-now-empty.json", "/listens", "listens.json")));

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        assertThat(data.currentTrack().name()).isEqualTo("Fixture Song");
        assertThat(data.currentTrack().artist()).isEqualTo("Artist One");
        assertThat(data.currentTrack().isPlaying()).isFalse();
        assertThat(data.currentTrack().timeAgo()).isEqualTo("2 hours ago");
        assertThat(data.currentTrack().userPlayCount()).isEqualTo(1);
        assertThat(data.currentTrack().imageBase64()).isNotEqualTo(CoverImageLoader.FALLBACK_BASE64);
        assertThat(data.topArtists()).extracting(SimpleItem::title, SimpleItem::subtitle)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Artist One", "1 plays"),
                        org.assertj.core.groups.Tuple.tuple("Artist Two", "1 plays"));
        assertThat(requests).anySatisfy(url -> assertThat(url.getQuery()).contains("count=1000"));
    }

    @Test
    void trackPlayingNowIsMarkedAndBorrowsTheCoverOfItsAlbum() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url,
                Map.of("/playing-now", "playing-now.json", "/listens", "listens.json")));

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        assertThat(data.currentTrack().name()).isEqualTo("Live Song");
        assertThat(data.currentTrack().isPlaying()).isTrue();
        assertThat(data.currentTrack().timeAgo()).isEqualTo("Now Playing");
        assertThat(data.currentTrack().imageBase64()).isNotEqualTo(CoverImageLoader.FALLBACK_BASE64);
    }

    @Test
    void longerPeriodsUseTheStatisticsOfTheMatchingRange() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url, Map.of(
                "/playing-now", "playing-now-empty.json", "/listens", "listens.json",
                "/artists", "stats-artists-month.json", "/release-groups", "stats-release-groups-month.json")));

        MusicDashboardData data = service.getDashboardData(LISTENER, "1month").block();

        assertThat(data.topArtists()).extracting(SimpleItem::title, SimpleItem::subtitle).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Artist Two", "40 plays"),
                org.assertj.core.groups.Tuple.tuple("Artist One", "31 plays"),
                org.assertj.core.groups.Tuple.tuple("Artist Three", "12 plays"));
        assertThat(data.topAlbums()).extracting(SimpleItem::title, SimpleItem::subtitle, SimpleItem::extraInfo)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Album Two", "Artist Two", "38 plays"),
                        org.assertj.core.groups.Tuple.tuple("Album One", "Artist One", "30 plays"),
                        org.assertj.core.groups.Tuple.tuple("Album Three", "Artist Three", "9 plays"));
        assertThat(data.topAlbums().get(2).imageBase64()).isEqualTo(CoverImageLoader.albumPlaceholder("Album Three", "Artist Three"));
        assertThat(requests).filteredOn(url -> url.getPath().startsWith("/1/stats/"))
                .allSatisfy(url -> assertThat(url.getQuery()).contains("range=month"));
    }

    @Test
    void statisticsNotComputedYetGiveEmptyListsInsteadOfAFailure() {
        SourceHealthTracker health = new SourceHealthTracker(Clock.fixed(NOW, ZoneOffset.UTC),
                StatusProperties.defaults(), new AllowedUsers(LISTENER, "", 10));
        ListenBrainzService service = service(LISTENER, url -> byPath(url, Map.of(
                "/playing-now", "playing-now-empty.json", "/listens", "listens.json",
                "/artists", "", "/release-groups", "")), health);

        MusicDashboardData data = service.getDashboardData(LISTENER, "1month").block();

        assertThat(data.topArtists()).isEmpty();
        assertThat(data.topAlbums()).isEmpty();
        assertThat(health.report().sources().get("lastfm").lastError()).isNull();
    }

    @Test
    void unknownPeriodsShareTheSevenDayCacheEntryAndOneUpstreamFetch() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url,
                Map.of("/playing-now", "playing-now-empty.json", "/listens", "listens.json")));

        service.getDashboardData(LISTENER, "junk-1").block();
        long afterFirst = requests.stream().filter(url -> url.getQuery() != null
                && url.getQuery().contains("count=1000")).count();
        service.getDashboardData(LISTENER, "junk-2").block();
        service.getDashboardData(LISTENER, "7day").block();
        long afterAll = requests.stream().filter(url -> url.getQuery() != null
                && url.getQuery().contains("count=1000")).count();

        assertThat(afterFirst).isPositive();
        assertThat(afterAll).isEqualTo(afterFirst);
    }

    @Test
    void coverReleaseIdThatIsNotAUuidIsNotRequested() {
        ListenBrainzService service = service(LISTENER, url -> byPath(url,
                Map.of("/playing-now", "playing-now-empty.json", "/listens", "listens.json")));

        String url = ReflectionTestUtils.invokeMethod(service, "coverUrl", "../../evil", 1L);

        assertThat(url).isNull();
    }

    @Test
    void upstreamErrorIsReportedWithItsStatusAndTheCardFallsBackToNoTrack() {
        SourceHealthTracker health = new SourceHealthTracker(Clock.fixed(NOW, ZoneOffset.UTC),
                StatusProperties.defaults(), new AllowedUsers(LISTENER, "", 10));
        ListenBrainzService service = service(LISTENER, url -> ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("{\"code\":429,\"error\":\"rate limited\"}").build(), health);

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        assertThat(data.currentTrack().name()).isEqualTo("No Track");
        assertThat(health.report().sources().get("lastfm").lastError()).startsWith("HTTP 429");
    }

    private static ListenBrainzProperties pagedProperties(int pageSize, int maxPages) {
        return new ListenBrainzProperties("https://api.listenbrainz.example.test", LISTENER,
                "github-stats-api/1.0", pageSize, maxPages, 100,
                "https://coverartarchive.example.test", 250,
                List.of("coverartarchive.example.test"), 3, 100,
                Duration.ofSeconds(10), Duration.ofSeconds(30),
                500, 220, 64, 0.85f, 8);
    }

    private static List<String> maxTsRequested(List<URI> requests) {
        return requests.stream()
                .filter(url -> url.getPath().endsWith("/listens"))
                .map(url -> url.getQuery() == null ? "" : url.getQuery())
                .map(query -> query.contains("max_ts=") ? query.substring(query.indexOf("max_ts=") + 7).split("&")[0] : "none")
                .toList();
    }

    /**
     * ListenBrainz treats max_ts as exclusive. The next page is requested with oldest + 1 so a listen
     * sharing the boundary second is not skipped; the overlapping listen is returned only once.
     */
    @Test
    void pageBoundaryWithSharedTimestampDoesNotMissListens() {
        ListenBrainzService service = service(LISTENER, url -> {
            String path = url.getPath();
            String query = url.getQuery() != null ? url.getQuery() : "";
            if (path.endsWith("/playing-now")) {
                return MusicFixtures.json(recorded("playing-now-empty.json"));
            } else if (path.endsWith("/listens")) {
                if (query.contains("max_ts=1764989401")) {
                    return MusicFixtures.json(recorded("listens-page2-shared-ts.json"));
                } else if (query.contains("max_ts=")) {
                    return MusicFixtures.json("{\"payload\":{\"count\":0,\"listens\":[],\"user_id\":\"fixture-listener\"}}");
                }
                return MusicFixtures.json(recorded("listens-page1-shared-ts.json"));
            }
            throw new AssertionError("Unexpected request: " + url);
        });
        ReflectionTestUtils.setField(service, "properties", pagedProperties(2, 5));

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        assertThat(data.topArtists()).extracting(SimpleItem::title)
                .containsExactlyInAnyOrder("Artist One", "Artist Two", "Artist Three");
        assertThat(data.topArtists()).extracting(SimpleItem::subtitle).doesNotContain("2 plays");
    }

    /** A full page on a single second cannot advance with oldest + 1; the cursor must still move forward. */
    @Test
    void singleSecondPageMovesTheCursorForward() {
        ListenBrainzService service = service(LISTENER, url -> {
            String path = url.getPath();
            String query = url.getQuery() != null ? url.getQuery() : "";
            if (path.endsWith("/playing-now")) {
                return MusicFixtures.json(recorded("playing-now-empty.json"));
            } else if (path.endsWith("/listens")) {
                if (query.contains("max_ts=1764989401")) {
                    return MusicFixtures.json(recorded("listens-page2-shared-ts.json"));
                } else if (query.contains("max_ts=")) {
                    return MusicFixtures.json("{\"payload\":{\"count\":0,\"listens\":[],\"user_id\":\"fixture-listener\"}}");
                }
                return MusicFixtures.json(recorded("listens-page1-shared-ts.json"));
            }
            throw new AssertionError("Unexpected request: " + url);
        });
        ReflectionTestUtils.setField(service, "properties", pagedProperties(2, 10));

        service.getDashboardData(LISTENER, "7day").block();

        // first page, then oldest + 1, then the single-second page falls back to oldest (exclusive);
        // the extra unbounded request is the recent-listens lookup used for covers
        assertThat(maxTsRequested(requests)).containsSubsequence("none", "1764989401", "1764989400")
                .hasSize(4);
    }

    /** Reaching maxPages with more data available is reported in the log. */
    @Test
    void pageLimitLogsWarningWhenReached() {
        Logger logger = (Logger) LoggerFactory.getLogger(ListenBrainzService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            ListenBrainzService service = service(LISTENER, url -> {
                String path = url.getPath();
                if (path.endsWith("/playing-now")) {
                    return MusicFixtures.json(recorded("playing-now-empty.json"));
                } else if (path.endsWith("/listens")) {
                    return MusicFixtures.json(recorded("listens-page1-limit.json"));
                }
                throw new AssertionError("Unexpected request: " + url);
            });
            ReflectionTestUtils.setField(service, "properties", pagedProperties(2, 1));

            service.getDashboardData(LISTENER, "7day").block();

            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains("maxPages limit (1)"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    /**
     * Regression test for: Cold 7-day summary can time out.
     * The summaryTimeout is 20s by default but fetching listens + covers can exceed this.
     * The fix increases the default summaryTimeout.
     */
    @Test
    void summaryTimeoutIsConfigurableAndDefaultsToHigherValue() {
        // Verify the default summaryTimeout is at least 30s to accommodate
        // multiple page fetches + cover loads
        ListenBrainzProperties defaults = ListenBrainzProperties.defaults();
        assertThat(defaults.summaryTimeout().getSeconds()).isGreaterThanOrEqualTo(30);
    }

    /**
     * Regression test for: Unset LISTENBRAINZ_USER not reported to health tracker.
     * When listener is empty, the health tracker should record a failure.
     */
    @Test
    void emptyListenerRecordsHealthFailure() {
        SourceHealthTracker health = mock(SourceHealthTracker.class);
        when(health.isOwner("github-user")).thenReturn(true);
        when(health.report()).thenReturn(new SourceHealthTracker.Report("ok", Map.of()));

        ListenBrainzService service = service("  ", url -> {
            throw new AssertionError("No request expected when listener is empty: " + url);
        }, health);

        service.getDashboardData("github-user", "7day").block();

        // Should have recorded a failure for the missing listener configuration
        verify(health).failure(eq(CacheConfig.LASTFM_RECENT), eq("github-user"), any(Throwable.class));
    }
}
