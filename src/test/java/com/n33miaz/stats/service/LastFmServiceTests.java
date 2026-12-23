package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.cache.support.SimpleCacheManager;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class LastFmServiceTests {

    private static final String USER = "fixture-listener";
    private static final String PERIOD = "7day";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final Pattern EMBEDDED_IMAGE = Pattern.compile(
            "<image[^>]+href=['\"]data:image/[^;]+;base64,([^'\"]+)['\"]");

    @Test
    void rendersTenCoversWithinSizeBudget() throws IOException {
        AtomicInteger downloads = new AtomicInteger();
        LastFmService service = createService(() -> {
            byte[] distinctImage;
            try {
                distinctImage = createCover(downloads.incrementAndGet());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            return ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE)
                    .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(distinctImage)))
                    .build();
        });

        var data = service.getDashboardData(USER, PERIOD).block(TIMEOUT);
        String svg = new SvgService(java.time.Clock.systemDefaultZone()).generateMusicDashboard(data, Map.of(), false, "7 days", "");
        var images = EMBEDDED_IMAGE.matcher(svg).results().map(match -> match.group(1)).toList();

        assertThat(images).hasSize(10);
        var sizes = images.stream().map(image -> {
            try {
                var decoded = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(image)));
                return decoded.getWidth() + "x" + decoded.getHeight();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).toList();
        assertThat(sizes).containsOnlyOnce("220x165").filteredOn(size -> !size.equals("220x165")).containsOnly("64x48");
        assertThat(svg.getBytes(StandardCharsets.UTF_8)).hasSizeLessThan(100_000);
        assertThat(svg).contains(
                "<svg width=\"800\" height=\"215\" viewBox=\"0 0 800 215\"",
                "<image x=\"25\" y=\"50\" width=\"110\" height=\"110\"",
                "<image width='32' height='32'");

        assertThat(downloads.get()).isEqualTo(10);
        service.refreshDashboardData(USER, PERIOD).block(TIMEOUT);
        assertThat(downloads.get()).isEqualTo(10);
    }

    @Test
    void keepsPlaceholderAndRetriesFailedDownloads() {
        AtomicInteger downloads = new AtomicInteger();
        LastFmService service = createService(() -> {
            downloads.incrementAndGet();
            return ClientResponse.create(HttpStatus.NOT_FOUND).build();
        });

        var data = service.getDashboardData(USER, PERIOD).block(TIMEOUT);
        String placeholder = data.currentTrack().imageBase64();

        assertThat(placeholder).startsWith("data:image/svg+xml;base64,");
        assertThat(data.topArtists()).allSatisfy(item -> assertThat(item.imageBase64())
                .startsWith("data:image/svg+xml;base64,").isNotEqualTo(placeholder));
        assertThat(data.topAlbums()).allSatisfy(item -> assertThat(item.imageBase64())
                .startsWith("data:image/svg+xml;base64,").isNotEqualTo(placeholder));
        assertThat(data.topAlbums().stream().map(SimpleItem::imageBase64).distinct()).hasSize(5);
        assertThat(data.topArtists().stream().map(SimpleItem::imageBase64))
                .doesNotContainAnyElementsOf(data.topAlbums().stream().map(SimpleItem::imageBase64).toList());
        assertThat(downloads.get()).isEqualTo(10);
        service.refreshDashboardData(USER, PERIOD).block(TIMEOUT);
        assertThat(downloads.get()).isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({"4097,1", "1,4097", "4001,4000"})
    void usesPlaceholderForOversizedCoverSources(int width, int height) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY), "png", output);
        byte[] oversized = output.toByteArray();
        LastFmService service = createService(() -> ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE)
                .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(oversized)))
                .build());

        var data = service.getDashboardData(USER, PERIOD).block(TIMEOUT);

        assertThat(oversized).hasSizeLessThan(10_000);
        assertThat(data.currentTrack().imageBase64()).startsWith("data:image/svg+xml;base64,");
        assertThat(data.topArtists())
                .allSatisfy(item -> assertThat(item.imageBase64()).startsWith("data:image/svg+xml;base64,"));
        assertThat(data.topAlbums())
                .allSatisfy(item -> assertThat(item.imageBase64()).startsWith("data:image/svg+xml;base64,"));
    }

    @Test
    void unknownPeriodSharesTheSevenDayCacheEntry() {
        LastFmService service = createService(() -> ClientResponse.create(HttpStatus.NOT_FOUND).build());

        service.getDashboardData(USER, "arbitrary-period-1").block(TIMEOUT);

        var cache = ((SimpleCacheManager) ReflectionTestUtils.getField(service, "cacheManager"))
                .getCache(CacheConfig.LASTFM_STATIC);
        assertThat(cache.get(USER + "_arbitrary-period-1")).isNull();
        assertThat(cache.get(USER + "_7day")).isNotNull();
    }

    private LastFmService createService(Supplier<ClientResponse> coverResponse) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            if ("covers.example.test".equals(request.url().getHost())) {
                return Mono.fromSupplier(coverResponse);
            }
            String method = request.url().getQuery().split("&")[0].substring("method=".length());
            String json = switch (method) {
                case "user.getrecenttracks" -> """
                        {"recenttracks":{"track":[{"name":"Fixture Song","artist":{"#text":"Fixture Artist"},
                        "album":{"#text":"Fixture Album"},"image":%s}]}}
                        """.formatted(image("recent"));
                case "user.gettopartists" -> """
                        {"topartists":{"artist":[%s]}}
                        """.formatted(rankingEntries("artist", 4));
                case "user.gettopalbums" -> """
                        {"topalbums":{"album":[%s]}}
                        """.formatted(rankingEntries("album", 5));
                case "artist.gettopalbums" -> """
                        {"topalbums":{"album":[]}}
                        """;
                case "track.getInfo" -> """
                        {"track":{"userplaycount":"12"}}
                        """;
                default -> throw new AssertionError("Unexpected Last.fm method: " + method);
            };
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE).body(json).build());
        });
        LastFmService service = new LastFmService(builder);
        var cacheManager = (SimpleCacheManager) new CacheConfig().cacheManager();
        cacheManager.initializeCaches();
        ReflectionTestUtils.setField(service, "apiKey", "fixture-key");
        ReflectionTestUtils.setField(service, "cacheManager", cacheManager);
        return service;
    }

    private String rankingEntries(String kind, int count) {
        return IntStream.range(0, count).mapToObj(index -> """
                {"name":"Fixture %s %d","playcount":"8","artist":{"#text":"Fixture Artist"},"image":%s}
                """.formatted(kind, index, image(kind + index))).collect(Collectors.joining(","));
    }

    private String image(String id) {
        return """
                [{"#text":"https://covers.example.test/%s","size":"extralarge"}]
                """.formatted(id);
    }

    private byte[] createCover(long seed) throws IOException {
        BufferedImage cover = new BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB);
        Random colors = new Random(seed);
        for (int y = 0; y < cover.getHeight(); y++) {
            for (int x = 0; x < cover.getWidth(); x++) {
                cover.setRGB(x, y, colors.nextInt(0x1000000));
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(cover, "png", output);
        return output.toByteArray();
    }
}
