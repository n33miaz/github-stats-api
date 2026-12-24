package com.n33miaz.stats.capacity;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.n33miaz.stats.capacity.LoadResult.Outcome;
import com.n33miaz.stats.capacity.LoadResult.Response;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService.LanguageStat;
import com.n33miaz.stats.service.GithubService.Rank;
import com.n33miaz.stats.service.GithubService.StatsData;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.SvgService.SvgMergeItem;
import com.n33miaz.stats.service.WeeklyFocus;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LoadResultTest {

    private final SvgService svg = new SvgService(Clock.systemUTC());

    private String statsCard(int commits, String time) {
        return svg.generateStatsCard(new StatsData(commits, 987, 14, 87, 23, new Rank("A", 20)), Map.of(), false,
                time);
    }

    /** The contribution grid of a user with that many contributions, all on one day. */
    static String contribCard(int contributions) {
        LocalDate day = LocalDate.of(2026, 1, 1);
        var week = new GithubContributionResponse.Week(List.of(
                new GithubContributionResponse.ContributionDay(day.toString(), contributions, "#40c463")));
        var calendar = new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(List.of(week))))));
        return new ContribService().render(calendar, null, day, new ContribService.Options(
                ContribService.Animation.NONE, ContribService.Metric.CONTRIBUTIONS, 11, 3, 1,
                ContribService.DARK_LEVELS, "0d1117", "c9d1d9", "30363d", "f78166", false, false, 4, 7));
    }

    private String langsCard(List<LanguageStat> github, List<WakaTimeStatsResponse.Item> weekly) {
        return svg.generateLanguageCard(github, new WakaTimeStatsResponse.Data(weekly, List.of(), null), Map.of(),
                false, "https://example.invalid", WeeklyFocus.Mode.REAL, Set.of());
    }

    /** One repository card per commit count, in a row. */
    private String pinsCard(int... commits) {
        return svg.mergeSvgsHorizontal(Arrays.stream(commits)
                .mapToObj(count -> new GithubResponse.Repository("alpha", "Sample project", 12, 3,
                        new GithubResponse.PrimaryLanguage("Java", "#b07219"),
                        new GithubResponse.ObjectData(new GithubResponse.History(count))))
                .map(repo -> new SvgMergeItem(
                        svg.generateRepoCard(repo, Map.of(), false, true, null, 30, 300, 400), null))
                .toList(), 15);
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
    void contributionGridNeedsContributions() {
        assertEquals(Outcome.COMPLETE, LoadResult.outcome("/api/contrib", 200, contribCard(987)));
        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/contrib", 200, contribCard(0)));
    }

    @Test
    void languagesCardNeedsBothLists() {
        List<LanguageStat> github = List.of(new LanguageStat("Java", "#b07219", 1000, 100));
        List<WakaTimeStatsResponse.Item> weekly = List.of(new WakaTimeStatsResponse.Item("Java", 100, "1 hr"));

        assertEquals(Outcome.COMPLETE, LoadResult.outcome("/api/langs", 200, langsCard(github, weekly)));
        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/langs", 200, langsCard(List.of(), weekly)),
                "no GitHub languages");
        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/langs", 200, langsCard(github, List.of())),
                "no weekly languages");
    }

    @Test
    void pinsCardNeedsTheDataOfEveryRepository() {
        int commits = CapacityHarness.REPO_COMMITS;

        assertEquals(Outcome.COMPLETE,
                LoadResult.outcome("/api/layout/pins", 200, pinsCard(commits, commits, commits)));
        assertEquals(Outcome.DEGRADED, LoadResult.outcome("/api/layout/pins", 200, pinsCard(commits, 0, commits)));
    }

    @Test
    void emptyCardIsDegradedOnEveryRequestedPath() {
        for (String path : List.of("/api/stats", "/api/streak", "/api/langs", "/api/graph", "/api/contrib",
                "/api/music", "/api/layout/pins")) {
            assertEquals(Outcome.DEGRADED, LoadResult.outcome(path, 200, "<svg></svg>"), path);
        }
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
