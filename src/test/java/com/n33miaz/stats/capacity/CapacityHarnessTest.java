package com.n33miaz.stats.capacity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.n33miaz.stats.service.CacheMaintenanceService;
import com.n33miaz.stats.service.SvgService;
import com.sun.net.httpserver.HttpServer;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.caffeine.CaffeineCacheManager;

/** Covers the accounting of the harness; it never starts the application or a load run. */
class CapacityHarnessTest {

    @Test
    void loadSeparatesCompleteDegradedAndRefusedResponses() throws Exception {
        String loading = new SvgService(Clock.systemUTC())
                .generateLoadingCard("Loading Langs...", 800, 215, Map.of(), false);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        respond(server, "/api/contrib", 200, LoadResultTest.contribCard(987));
        respond(server, "/api/langs", 200, loading);
        respond(server, "/api/stats", 429, "Too many requests");
        server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();

            LoadResult result = CapacityHarness.load(client, List.of(URI.create(base + "/api/contrib?username=a"),
                    URI.create(base + "/api/langs?username=a"), URI.create(base + "/api/stats?username=a")));

            assertEquals("complete=1 degraded=1 refused=1 failed=0", result.counts());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void losingOneOfTwoOwnerKeysIsReported() {
        CaffeineCacheManager caches = new CaffeineCacheManager("summary", "stats");
        caches.getCache("summary").put("owner-demo:0", "today");
        caches.getCache("summary").put("owner-demo:7", "week");
        caches.getCache("summary").put("user-01:7", "week");
        caches.getCache("stats").put("owner-demo", "stats");
        Map<String, Set<String>> before = CapacityHarness.ownerKeys(caches);

        caches.getCache("summary").evict("owner-demo:0");
        caches.getCache("summary").evict("user-01:7");
        Map<String, Set<String>> after = CapacityHarness.ownerKeys(caches);

        assertEquals(Map.of("summary", Set.of("owner-demo:0")), CapacityHarness.lostKeys(before, after));
    }

    @Test
    void losingEveryOwnerKeyIsReportedAndNewKeysAreNot() {
        Map<String, Set<String>> before = Map.of("summary", Set.of("owner-demo:0", "owner-demo:7"),
                "stats", Set.of("owner-demo"));
        Map<String, Set<String>> after = Map.of("stats", Set.of("owner-demo", "owner-demo:new"));

        assertEquals(Map.of("summary", Set.of("owner-demo:0", "owner-demo:7")),
                CapacityHarness.lostKeys(before, after));
    }

    @Test
    void endOfTheStartupRefreshIsSeenInTheApplicationLog() {
        PrintStream console = System.out;
        try {
            CountDownLatch finished = CapacityHarness.watchStartupRefresh();
            Logger log = LoggerFactory.getLogger(CacheMaintenanceService.class);

            log.info("--- [Startup] still warming up ---");
            assertEquals(1, finished.getCount());

            log.info("--- [Maintenance] Ciclo finished ---");
            assertEquals(0, finished.getCount());
        } finally {
            System.setOut(console);
        }
    }

    private static void respond(HttpServer server, String path, int status, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }
}
