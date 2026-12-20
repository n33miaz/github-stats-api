package com.n33miaz.stats.service;

import com.n33miaz.stats.config.ListenBrainzProperties;
import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ListenBrainzCoverTest {

    private static final String LISTENER = "fixture-listener";
    private static final Instant NOW = Instant.ofEpochSecond(1764990000L + 7200);
    private static final String SVG_PREFIX = "data:image/svg+xml;base64,";

    private final List<URI> coverRequests = new CopyOnWriteArrayList<>();

    private static String release(int index) {
        return "00000000-0000-4000-8000-%012d".formatted(index);
    }

    private static byte[] noise(int side, long seed) {
        BufferedImage image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        int base = new Random(seed).nextInt(0x1000000);
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                image.setRGB(x, y, (x / 8 + y / 8) % 2 == 0 ? base : base ^ 0x3f3f3f);
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", output);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return output.toByteArray();
    }

    private static BufferedImage decode(String dataUri) throws IOException {
        String payload = dataUri.substring(dataUri.indexOf(',') + 1);
        return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(payload)));
    }

    /** The cover server answers a square image whose side depends on the requested file. */
    private ListenBrainzService service(String listens, String artists, String groups, IntUnaryOperator sourceSide) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            URI url = request.url();
            if (MusicFixtures.COVER_HOST.equals(url.getHost())) {
                coverRequests.add(url);
                String[] segments = url.getPath().split("/");
                int requested = Integer.parseInt(segments[3].substring(segments[3].indexOf('-') + 1,
                        segments[3].indexOf('.')));
                byte[] bytes = noise(sourceSide.applyAsInt(requested), segments[2].hashCode());
                return Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE)
                        .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(bytes))).build());
            }
            String path = url.getPath();
            if (path.endsWith("/playing-now")) {
                return Mono.just(MusicFixtures.json("{\"payload\":{\"count\":0,\"listens\":[],\"playing_now\":true}}"));
            }
            if (path.endsWith("/listens")) return Mono.just(MusicFixtures.json(listens));
            if (path.endsWith("/artists")) return Mono.just(MusicFixtures.json(artists));
            if (path.endsWith("/release-groups")) return Mono.just(MusicFixtures.json(groups));
            throw new AssertionError("Unexpected request: " + url);
        });
        ListenBrainzProperties properties = ListenBrainzProperties.defaults().withUser(LISTENER);
        properties = new ListenBrainzProperties("https://api.listenbrainz.example.test", LISTENER,
                properties.userAgent(), properties.pageSize(), properties.maxPages(), properties.coverLookupListens(),
                "https://" + MusicFixtures.COVER_HOST, properties.coverSize(), List.of(MusicFixtures.COVER_HOST),
                properties.coverMaxRedirects(), properties.statsReleaseGroups(), Duration.ofSeconds(10),
                Duration.ofSeconds(20), properties.lastPlayedCoverSource(), properties.lastPlayedCoverSize(),
                properties.listCoverSize(), properties.jpegQuality(), properties.coverMaxAttempts());
        ListenBrainzService service = new ListenBrainzService(builder, Clock.fixed(NOW, ZoneOffset.UTC), properties);
        ReflectionTestUtils.setField(service, "cacheManager", MusicFixtures.cacheManager());
        return service;
    }

    private static String listensWith(int release) {
        return "{\"payload\":{\"count\":1,\"listens\":[{\"listened_at\":" + (NOW.getEpochSecond() - 7200)
                + ",\"track_metadata\":{\"artist_name\":\"Artist One\",\"track_name\":\"Song\","
                + "\"release_name\":\"Album One\",\"mbid_mapping\":{\"caa_id\":11,\"caa_release_mbid\":\""
                + release(release) + "\"}}}]}}";
    }

    private static String groupJson(String artist, String album, Integer release, int plays) {
        String cover = release == null ? "\"caa_id\":null,\"caa_release_mbid\":null"
                : "\"caa_id\":" + release + "0,\"caa_release_mbid\":\"" + release(release) + "\"";
        return "{\"artist_name\":\"" + artist + "\"," + cover + ",\"listen_count\":" + plays
                + ",\"release_group_name\":\"" + album + "\"}";
    }

    private static final String ARTISTS = "{\"payload\":{\"artists\":["
            + "{\"artist_name\":\"Artist One\",\"listen_count\":40},"
            + "{\"artist_name\":\"Artist Two\",\"listen_count\":30},"
            + "{\"artist_name\":\"Artist Three\",\"listen_count\":20}]}}";

    private static String groups(String... entries) {
        return "{\"payload\":{\"release_groups\":[" + String.join(",", entries) + "]}}";
    }

    private static Set<String> images(List<SimpleItem> items) {
        return items.stream().map(SimpleItem::imageBase64).collect(Collectors.toSet());
    }

    @Test
    void artistImageNeverRepeatsAnAlbumImageEvenWhenItsTopAlbumIsNumberOne() {
        ListenBrainzService service = service("", ARTISTS, groups(
                groupJson("Artist One", "Album One", 1, 30),
                groupJson("Artist Two", "Album Two", 2, 20),
                groupJson("Artist Three", "Album Three", 3, 10),
                groupJson("Artist One", "Album Four", 4, 5)), side -> 300);

        MusicDashboardData data = service.getDashboardData(LISTENER, "1month").block();

        assertThat(data.topAlbums()).hasSize(3);
        assertThat(data.topArtists()).hasSize(3);
        Set<String> albumImages = images(data.topAlbums());
        assertThat(data.topArtists()).allSatisfy(artist -> assertThat(albumImages).doesNotContain(artist.imageBase64()));
        assertThat(data.topArtists()).allSatisfy(artist ->
                assertThat(artist.imageBase64()).isNotEqualTo(CoverImageLoader.FALLBACK_BASE64));
        assertThat(data.topArtists().get(0).imageBase64()).doesNotStartWith(SVG_PREFIX);
        assertThat(data.topArtists().get(1).imageBase64()).startsWith(SVG_PREFIX);
        assertThat(images(data.topArtists())).hasSize(3);
    }

    @Test
    void albumWithoutCoverGetsItsOwnPlaceholderDistinctFromTheVinylAndTheArtistImages() {
        ListenBrainzService service = service("", ARTISTS, groups(
                groupJson("Artist One", "Album One", null, 30),
                groupJson("Artist Two", "Album Two", null, 20),
                groupJson("Artist Three", "Album Three", 3, 10)), side -> 300);

        MusicDashboardData data = service.getDashboardData(LISTENER, "1month").block();

        List<SimpleItem> albums = data.topAlbums();
        assertThat(albums.get(0).imageBase64()).startsWith(SVG_PREFIX)
                .isNotEqualTo(CoverImageLoader.FALLBACK_BASE64);
        assertThat(albums.get(1).imageBase64()).startsWith(SVG_PREFIX)
                .isNotEqualTo(CoverImageLoader.FALLBACK_BASE64)
                .isNotEqualTo(albums.get(0).imageBase64());
        assertThat(albums.get(2).imageBase64()).doesNotStartWith(SVG_PREFIX);
        assertThat(images(data.topArtists())).doesNotContainAnyElementsOf(images(albums));
        assertThat(albums.get(0).imageBase64())
                .isEqualTo(service.getDashboardData(LISTENER, "1month").block().topAlbums().get(0).imageBase64());
    }

    @Test
    void lastPlayedCoverIsEncodedAtTwiceItsDisplaySizeFromAFiveHundredPixelSource() throws IOException {
        ListenBrainzService service = service(listensWith(1), "", "", side -> side);

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        BufferedImage cover = decode(data.currentTrack().imageBase64());
        assertThat(cover.getWidth()).isEqualTo(220);
        assertThat(cover.getHeight()).isEqualTo(220);
        assertThat(coverRequests).anySatisfy(url -> assertThat(url.getPath()).endsWith("-500.jpg"));
    }

    @Test
    void lastPlayedCoverIsNeverUpscaled() throws IOException {
        ListenBrainzService service = service(listensWith(1), "", "", side -> 100);

        MusicDashboardData data = service.getDashboardData(LISTENER, "7day").block();

        BufferedImage cover = decode(data.currentTrack().imageBase64());
        assertThat(cover.getWidth()).isEqualTo(100);
        assertThat(cover.getHeight()).isEqualTo(100);
    }

    @Test
    void listThumbnailsAreEncodedAtSixtyFourPixels() throws IOException {
        ListenBrainzService service = service("", ARTISTS, groups(
                groupJson("Artist One", "Album One", 1, 30),
                groupJson("Artist Two", "Album Two", 2, 20),
                groupJson("Artist Three", "Album Three", 3, 10),
                groupJson("Artist One", "Album Four", 4, 5)), side -> side);

        MusicDashboardData data = service.getDashboardData(LISTENER, "1month").block();

        BufferedImage album = decode(data.topAlbums().get(0).imageBase64());
        assertThat(album.getWidth()).isEqualTo(64);
        assertThat(album.getHeight()).isEqualTo(64);
        BufferedImage artist = decode(data.topArtists().get(0).imageBase64());
        assertThat(artist.getWidth()).isEqualTo(64);
        assertThat(coverRequests).allSatisfy(url -> assertThat(url.getPath()).endsWith("-250.jpg"));
    }
}
