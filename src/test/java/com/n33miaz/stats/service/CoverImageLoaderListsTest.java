package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class CoverImageLoaderListsTest {

    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();

    private static byte[] noise(long seed) {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        int base = new Random(seed).nextInt(0x1000000);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                image.setRGB(x, y, (x / 4 + y / 4) % 2 == 0 ? base : base ^ 0x3f3f3f);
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

    private CoverImageLoader loader(Duration delay) {
        WebClient client = WebClient.builder().exchangeFunction(request -> {
            byte[] bytes = noise(request.url().toString().hashCode());
            return Mono.fromRunnable(() -> peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max))
                    .then(Mono.just(ClientResponse.create(HttpStatus.OK)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE)
                            .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(bytes))).build()))
                    .delayElement(delay)
                    .doFinally(signal -> inFlight.decrementAndGet());
        }).build();
        return new CoverImageLoader(client, () -> null, Set.of(), 0);
    }

    private static CoverImageLoader.AlbumPick album(String title, String artist, String url) {
        return new CoverImageLoader.AlbumPick(title, artist, "1 plays", List.of(url), Mono.just(List.of()));
    }

    private static CoverImageLoader.ArtistPick artist(String name, String... urls) {
        return new CoverImageLoader.ArtistPick(name, "1 plays", List.of(urls), Mono.just(List.of()));
    }

    @Test
    void sameTitleByDifferentArtistsGetsDifferentPlaceholders() {
        assertThat(CoverImageLoader.albumPlaceholder("Greatest Hits", "Artist A"))
                .isNotEqualTo(CoverImageLoader.albumPlaceholder("Greatest Hits", "Artist B"));
    }

    @Test
    void initialsSkipCharactersIllegalInXml() {
        assertThat(CoverImageLoader.initials("\uD83D\u0001abc \uFFFEdef")).isEqualTo("AD");
        assertThat(CoverImageLoader.initials("\uDE00\u0000")).isEqualTo("?");
        assertThat(CoverImageLoader.initials("\uD801\uDC28bc <x>")).isEqualTo("\uD801\uDC00X");
    }

    @Test
    void resubscribingDoesNotReuseTheExclusionSets() {
        CoverImageLoader loader = loader(Duration.ZERO);
        var lists = loader.resolveLists(List.of(album("Al", "Ar", "https://c.test/a1")),
                List.of(artist("Ar", "https://c.test/a1", "https://c.test/p1")), 64);

        var first = lists.block();
        var second = lists.block();

        assertThat(second.artists().get(0).imageBase64()).isEqualTo(first.artists().get(0).imageBase64());
        assertThat(second.artists().get(0).imageBase64()).doesNotStartWith("data:image/svg+xml");
        assertThat(second.artists().get(0).imageBase64()).isNotEqualTo(second.albums().get(0).imageBase64());
    }

    @Test
    void albumCoversLoadInParallelAndKeepTheirOrder() {
        CoverImageLoader loader = loader(Duration.ofMillis(150));
        List<CoverImageLoader.AlbumPick> picks = List.of(album("A1", "X", "https://c.test/1"),
                album("A2", "X", "https://c.test/2"), album("A3", "X", "https://c.test/3"),
                album("A4", "X", "https://c.test/4"));

        var result = loader.resolveLists(picks, List.of(), 64).block(Duration.ofSeconds(10));

        assertThat(peak.get()).isGreaterThan(1);
        assertThat(result.albums()).extracting(item -> item.title()).containsExactly("A1", "A2", "A3", "A4");
    }

    @Test
    void attemptsPerEntryAreBoundedAcrossBothCandidateSources() {
        AtomicInteger requests = new AtomicInteger();
        WebClient client = WebClient.builder().exchangeFunction(request -> {
            requests.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        }).build();
        CoverImageLoader loader = new CoverImageLoader(client, () -> null, Set.of(), 0, 0.85f, 5);
        List<String> primary = java.util.stream.IntStream.range(0, 3).mapToObj(i -> "https://c.test/p" + i).toList();
        List<String> extra = java.util.stream.IntStream.range(0, 50).mapToObj(i -> "https://c.test/e" + i).toList();

        var result = loader.resolveLists(List.of(), List.of(new CoverImageLoader.ArtistPick("Ar", "1 plays", primary,
                Mono.just(extra))), 64).block(Duration.ofSeconds(10));

        assertThat(requests.get()).isEqualTo(5);
        assertThat(result.artists().get(0).imageBase64()).startsWith("data:image/svg+xml");
    }
}
