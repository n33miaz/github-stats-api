package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.ListenBrainzProperties;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One fixed listening week, served both as Last.fm and as ListenBrainz responses, so the two
 * sources can be compared on the same card.
 */
final class MusicFixtures {

    static final String USER = "fixture-listener";

    /** The last play is two hours before the test runs, so both sources print "2 hours ago". */
    static final Duration LAST_PLAYED_AGO = Duration.ofHours(2);
    static final Instant NOW = Instant.now();
    static final String COVER_HOST = "covers.example.test";

    /** Cover colours by album key; artist images are the cover of their top album. */
    static final Map<String, Color> COVERS = Map.of(
            "one", new Color(0xC0392B),
            "two", new Color(0x2980B9),
            "three", new Color(0x27AE60),
            "four", new Color(0x8E44AD),
            "five", new Color(0xF39C12));

    /** Release IDs are UUIDs in the real API; fixtures derive one from the short cover key. */
    static String releaseId(String key) {
        return "00000000-0000-4000-8000-%012d".formatted(List.of("one", "two", "three", "four", "five").indexOf(key) + 1);
    }

    static String coverKey(String releaseId) {
        for (String key : COVERS.keySet()) {
            if (releaseId(key).equals(releaseId)) return key;
        }
        throw new AssertionError("Unknown release: " + releaseId);
    }

    private MusicFixtures() {
    }

    static CacheManager cacheManager() {
        var cacheManager = (SimpleCacheManager) new CacheConfig().cacheManager();
        cacheManager.initializeCaches();
        return cacheManager;
    }

    static byte[] cover(String key) {
        Color color = COVERS.get(key);
        if (color == null) {
            throw new AssertionError("Unknown cover: " + key);
        }
        BufferedImage image = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, (x + y) % 16 < 8 ? color.getRGB() : color.darker().getRGB());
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

    static ClientResponse png(String key) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE)
                .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(cover(key))))
                .build();
    }

    static ClientResponse json(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(body).build();
    }

    static String lastFmImage(String key) {
        return "[{\"#text\":\"https://" + COVER_HOST + "/" + key + "\",\"size\":\"extralarge\"}]";
    }

    /** Last.fm answers for the fixed week: Fixture Song by Artist One, played 3 times. */
    static LastFmService lastFm() {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            if (COVER_HOST.equals(request.url().getHost())) {
                return Mono.just(png(request.url().getPath().substring(1)));
            }
            return Mono.just(json(lastFmBody(request)));
        });
        LastFmService service = new LastFmService(builder);
        ReflectionTestUtils.setField(service, "apiKey", "fixture-key");
        ReflectionTestUtils.setField(service, "cacheManager", cacheManager());
        return service;
    }

    private static String lastFmBody(ClientRequest request) {
        String method = request.url().getQuery().split("&")[0].substring("method=".length());
        return switch (method) {
            case "user.getrecenttracks" -> """
                    {"recenttracks":{"track":[{"name":"Fixture Song","artist":{"#text":"Artist One"},
                    "album":{"#text":"Album One"},"image":%s,"date":{"uts":"%d"}}]}}
                    """.formatted(lastFmImage("one"), lastPlayed());
            case "artist.gettopalbums" -> """
                    {"topalbums":{"album":[]}}
                    """;
            case "track.getInfo" -> """
                    {"track":{"userplaycount":"3"}}
                    """;
            case "user.gettopartists" -> """
                    {"topartists":{"artist":[
                    {"name":"Artist One","playcount":"5","image":%s},
                    {"name":"Artist Two","playcount":"4","image":%s},
                    {"name":"Artist Three","playcount":"3","image":%s}]}}
                    """.formatted(lastFmImage("one"), lastFmImage("two"), lastFmImage("three"));
            case "user.gettopalbums" -> """
                    {"topalbums":{"album":[
                    {"name":"Album One","playcount":"5","artist":{"#text":"Artist One"},"image":%s},
                    {"name":"Album Two","playcount":"4","artist":{"#text":"Artist Two"},"image":%s},
                    {"name":"Album Three","playcount":"2","artist":{"#text":"Artist Three"},"image":%s}]}}
                    """.formatted(lastFmImage("one"), lastFmImage("two"), lastFmImage("three"));
            default -> throw new AssertionError("Unexpected Last.fm method: " + method);
        };
    }

    static long lastPlayed() {
        return NOW.minus(LAST_PLAYED_AGO).getEpochSecond();
    }

    /**
     * The same week as ListenBrainz listens: Artist One 5 plays (Album One, Fixture Song 3 times),
     * Artist Two 4 (Album Two), Artist Three 3 (Album Three twice, one single without release),
     * plus one listen older than seven days that must not count.
     */
    static ListenBrainzService listenBrainz() {
        return listenBrainz(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    static ListenBrainzService listenBrainz(Clock clock) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            if (COVER_HOST.equals(request.url().getHost())) {
                String[] segments = request.url().getPath().split("/");
                return Mono.just(png(coverKey(segments[2])));
            }
            String path = request.url().getPath();
            if (path.endsWith("/playing-now")) {
                return Mono.just(json("{\"payload\":{\"count\":0,\"listens\":[],\"playing_now\":true}}"));
            }
            if (path.endsWith("/listens")) {
                return Mono.just(json(listenBrainzListens()));
            }
            throw new AssertionError("Unexpected ListenBrainz path: " + path);
        });
        ListenBrainzProperties properties = new ListenBrainzProperties("https://api.listenbrainz.example.test", "",
                "github-stats-api/1.0", 1000, 5, 100, "https://" + COVER_HOST, 250,
                List.of(COVER_HOST), 3, 100, Duration.ofSeconds(10), Duration.ofSeconds(20),
                500, 220, 64, 0.85f, 8);
        ListenBrainzService service = new ListenBrainzService(builder, clock, properties.withUser(USER));
        ReflectionTestUtils.setField(service, "cacheManager", cacheManager());
        return service;
    }

    private static String listenBrainzListens() {
        List<String> listens = new ArrayList<>();
        long last = lastPlayed();
        listens.add(listen(last, "Artist One", "Fixture Song", "Album One", "one"));
        listens.add(listen(last - 600, "Artist Two", "Song B1", "Album Two", "two"));
        listens.add(listen(last - 1200, "Artist One", "Fixture Song", "Album One", "one"));
        listens.add(listen(last - 1800, "Artist Three", "Song C1", "Album Three", "three"));
        listens.add(listen(last - 2400, "Artist Two", "Song B2", "Album Two", "two"));
        listens.add(listen(last - 3000, "Artist One", "Song A2", "Album One", "one"));
        listens.add(listen(last - 3600, "Artist Three", "Single C", null, null));
        listens.add(listen(last - 4200, "Artist Two", "Song B1", "Album Two", "two"));
        listens.add(listen(last - 4800, "Artist One", "Fixture Song", "Album One", "one"));
        listens.add(listen(last - 5400, "Artist Three", "Song C2", "Album Three", "three"));
        listens.add(listen(last - 6000, "Artist Two", "Song B3", "Album Two", "two"));
        listens.add(listen(last - 6600, "Artist One", "Song A3", "Album One", "one"));
        listens.add(listen(NOW.minus(Duration.ofDays(8)).getEpochSecond(),
                "Artist Old", "Old Song", "Old Album", "four"));
        return "{\"payload\":{\"count\":" + listens.size() + ",\"listens\":[" + String.join(",", listens) + "]}}";
    }

    private static String listen(long at, String artist, String track, String release, String cover) {
        String releaseField = release == null ? "" : ",\"release_name\":\"" + release + "\"";
        String mapping = cover == null ? "" : ",\"mbid_mapping\":{\"caa_id\":1,\"caa_release_mbid\":\"" + releaseId(cover) + "\"}";
        return "{\"listened_at\":" + at + ",\"track_metadata\":{\"artist_name\":\"" + artist
                + "\",\"track_name\":\"" + track + "\"" + releaseField + mapping + "}}";
    }

    static Set<String> coverKeys() {
        return COVERS.keySet();
    }
}
