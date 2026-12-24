package com.n33miaz.stats.capacity;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.n33miaz.stats.capacity.LoadResult.Outcome;
import com.n33miaz.stats.capacity.LoadResult.Response;
import com.n33miaz.stats.service.GithubService.Rank;
import com.n33miaz.stats.service.GithubService.StatsData;
import com.n33miaz.stats.service.SvgService;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LoadResultTest {

    private final SvgService svg = new SvgService(Clock.systemUTC());

    private String statsCard(int commits, String time) {
        return svg.generateStatsCard(new StatsData(commits, 987, 14, 87, 23, new Rank("A", 20)), Map.of(), false,
                time);
    }

    @Test
    void cardWithAllItsDataIsComplete() {
        assertEquals(Outcome.COMPLETE, LoadResult.outcome("/api/stats", 200,
                statsCard(CapacityHarness.COMMITS, CapacityHarness.ALL_TIME)));
    }

    @Test
    void loadingCardWithStatus200IsDegraded() {
        String loading = svg.generateLoadingCard("Loading Contributions...", 760, 140, Map.of(), false);

        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/contrib", 200, loading));
    }

    @Test
    void cardWithoutPartOfItsDataIsDegraded() {
        assertEquals(Outcome.DEGRADED,
                LoadResult.outcome("/api/stats", 200, statsCard(CapacityHarness.COMMITS, "")), "no coding time");
        assertEquals(Outcome.DEGRADED,
                LoadResult.outcome("/api/stats", 200, statsCard(0, CapacityHarness.ALL_TIME)), "no commit count");
    }

    @Test
    void cardDrawnFromStaleDataIsDegraded() {
        String stale = svg.withFootnote(statsCard(CapacityHarness.COMMITS, CapacityHarness.ALL_TIME),
                "data from 2026-01-01", Map.of());

        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/stats", 200, stale));
    }

    @Test
    void usageLimitAndAccessDeniedAreRefused() {
        assertEquals(Outcome.REFUSED, LoadResult.outcome("/api/stats", 429, "Too many requests"));
        assertEquals(Outcome.REFUSED, LoadResult.outcome("/api/stats", 200,
                "<svg><text>Acesso Limitado / Access Restricted</text></svg>"));
    }

    @Test
    void errorsAndOtherContentAreFailed() {
        assertEquals(Outcome.FAILED, LoadResult.outcome("/api/stats", 400, "<svg>Stats Error</svg>"));
        assertEquals(Outcome.FAILED, LoadResult.outcome("/api/contrib", 200, "{}"));
    }

    @Test
    void percentilesCoverCompleteCardsOnly() {
        LoadResult result = new LoadResult(List.of(
                new Response(Outcome.REFUSED, 1), new Response(Outcome.REFUSED, 2),
                new Response(Outcome.DEGRADED, 3), new Response(Outcome.FAILED, 60_000),
                new Response(Outcome.COMPLETE, 200), new Response(Outcome.COMPLETE, 100)));

        assertEquals("p50=100 p95=200 max=200 ms", result.latency());
        assertEquals("complete=2 degraded=1 refused=2 failed=1", result.counts());
    }

    @Test
    void latencyIsNotAvailableWithoutCompleteCards() {
        assertEquals("n/a (no complete card)",
                new LoadResult(List.of(new Response(Outcome.REFUSED, 1))).latency());
    }

    @Test
    void runFailsWhenACardIsMissingUnlessAllowed() {
        LoadResult refused = new LoadResult(List.of(
                new Response(Outcome.COMPLETE, 100), new Response(Outcome.REFUSED, 1)));

        assertThrows(IllegalStateException.class, () -> refused.requireComplete(false));
        assertDoesNotThrow(() -> refused.requireComplete(true));
        assertDoesNotThrow(() -> new LoadResult(List.of(new Response(Outcome.COMPLETE, 100))).requireComplete(false));
    }
}
