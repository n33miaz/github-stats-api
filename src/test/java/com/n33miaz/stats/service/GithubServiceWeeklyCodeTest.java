package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Data;
import com.n33miaz.stats.dto.WakaTimeStatsResponse.Item;
import com.n33miaz.stats.service.WeeklyFocus.Mode;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GithubServiceWeeklyCodeTest {

    private static final String PATCH = "@@ -1,2 +1,2 @@\\n context\\n-old\\n+new line\\n+more";

    private static Mono<ClientResponse> json(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json").body(body).build());
    }

    private static GithubService service(List<String> paths, boolean failCommits) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            String path = request.url().getPath();
            paths.add(path);
            if (path.equals("/users/demo/repos")) {
                return json("""
                        [{"name":"engine","fork":false},{"name":"copy","fork":true}]""");
            }
            if (failCommits) {
                return Mono.just(ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR).build());
            }
            if (path.equals("/repos/demo/engine/commits")) {
                return json("[{\"sha\":\"abc\"}]");
            }
            return json("{\"files\":[{\"filename\":\"src/lib.rs\",\"patch\":\"" + PATCH + "\"},"
                    + "{\"filename\":\"logo.png\"},{\"filename\":\"notes.xyz\",\"patch\":\"+x\"}]}");
        });
        GithubService service = new GithubService(builder, "test-token", Clock.systemUTC());
        ReflectionTestUtils.setField(service, "cacheManager",
                new ConcurrentMapCacheManager(CacheConfig.GITHUB_WEEKLY_CODE));
        return service;
    }

    @Test
    void sumsChangedBytesPerLanguageFromRecentCommits() {
        List<String> paths = new ArrayList<>();
        Map<String, Long> bytes = service(paths, false).fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        // "old" + "new line" + "more" = 3 + 8 + 4; context lines, binaries and unknown types are skipped.
        assertEquals(Map.of("Rust", 15L), bytes);
        assertTrue(paths.stream().noneMatch(p -> p.contains("/copy/")), "forks are not read");
    }

    @Test
    void secondCallIsServedFromCache() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, false);
        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));
        int calls = paths.size();

        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertEquals(calls, paths.size());
    }

    @Test
    void upstreamFailureYieldsEmptyMapAndIsNotCached() {
        List<String> paths = new ArrayList<>();
        GithubService service = service(paths, true);

        assertEquals(Map.of(), service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5)));
        AtomicInteger before = new AtomicInteger(paths.size());
        service.fetchWeeklyCodeBytes("demo").block(Duration.ofSeconds(5));

        assertTrue(paths.size() > before.get(), "a failed fetch is retried, not cached");
    }

    @Test
    void codeOnlyLanguageShowsUpThroughTheFocusSplit() {
        Map<String, Long> bytes = service(new ArrayList<>(), false).fetchWeeklyCodeBytes("demo")
                .block(Duration.ofSeconds(5));
        Data waka = new Data(List.of(new Item("Java", 100, "10 hrs")), List.of(), null);

        List<Item> code = WeeklyFocus.compute(waka, Set.of(), Mode.CODE, 5, bytes);
        List<Item> hybrid = WeeklyFocus.compute(waka, Set.of(), Mode.HYBRID, 5, bytes);

        assertEquals(List.of("Rust"), code.stream().map(Item::name).toList());
        assertEquals(Set.of("Rust", "Java"), Set.copyOf(hybrid.stream().map(Item::name).toList()));
    }
}
