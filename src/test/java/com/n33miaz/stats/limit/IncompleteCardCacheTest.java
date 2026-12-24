package com.n33miaz.stats.limit;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.controller.ContribController;
import com.n33miaz.stats.controller.StatsController;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** GitHub data is available, WakaTime data is not: how long the card may be kept by a proxy. */
class IncompleteCardCacheTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC);
    private static final String GUEST = "guest-demo";
    private static final String FULL = "public, max-age=3600";
    private static final String SHORT = "public, max-age=60";
    private static final String COMMITS = "class=\"stat-value\">120</text>";
    private static final String CODING_TIME = "12 hrs 34 mins";

    private HttpStatus wakaStatus = HttpStatus.OK;
    private UpstreamBudget budget;
    private SimpleCacheManager caches;
    private MockMvc client;

    @BeforeEach
    void setUp() {
        UsageLimitProperties properties = UsageGuardTest.limits(30, 60, Map.of(UpstreamBudget.Provider.WAKATIME, 10));
        budget = new UpstreamBudget(properties, CLOCK);
        UsageGuard guard = new UsageGuard(new AllowedUsers("owner-demo," + GUEST, "", 10), budget, properties, CLOCK);
        caches = (SimpleCacheManager) new CacheConfig().cacheManager();
        caches.initializeCaches();

        WakaTimeService waka = new WakaTimeService(WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(wakaStatus).header("Content-Type", "application/json")
                        .body(body(request.url().getPath())).build())),
                "http://wakatime.example.test/api/v1", CLOCK, budget, guard);
        ReflectionTestUtils.setField(waka, "apiKey", "test-key");
        ReflectionTestUtils.setField(waka, "cacheManager", caches);

        GithubService github = mock(GithubService.class);
        when(github.fetchUserStats(anyString())).thenReturn(Mono.just(
                new GithubService.StatsData(120, 150, 8, 30, 5, new GithubService.Rank("A", 40))));
        when(github.fetchStreakStats(anyString(), any()))
                .thenReturn(Mono.just(new StreakStatsDto(35, 2, "May 31 - Jun 1", 4, "May 1 - May 4")));
        when(github.fetchTopLanguages(anyString())).thenReturn(Mono.just(
                List.of(new GithubService.LanguageStat("Java", "b07219", 1000, 100))));
        var day = new GithubContributionResponse.ContributionDay("2026-06-01", 3, "#ebedf0");
        when(github.fetchContributions(anyString())).thenReturn(Mono.just(new GithubContributionResponse(
                new GithubContributionResponse.Data(new GithubContributionResponse.User(
                        new GithubContributionResponse.ContributionsCollection(
                                new GithubContributionResponse.ContributionCalendar(
                                        List.of(new GithubContributionResponse.Week(List.of(day))))))))));

        SvgService svg = new SvgService(CLOCK);
        StatsController stats = new StatsController();
        ReflectionTestUtils.setField(stats, "clock", CLOCK);
        ReflectionTestUtils.setField(stats, "githubService", github);
        ReflectionTestUtils.setField(stats, "wakaTimeService", waka);
        ReflectionTestUtils.setField(stats, "svgService", svg);
        ContribController contrib = new ContribController(new ContribService(), github, waka, svg,
                new CardCacheProperties(), CLOCK, "7");
        client = MockMvcBuilders.standaloneSetup(stats, contrib).build();
    }

    @Test
    void statsCardRefusedByTheUsageLimitExpiresSoon() throws Exception {
        reachReserve();

        var response = card("/api/stats");

        assertThat(response.getContentAsString()).contains(COMMITS).doesNotContain(CODING_TIME);
        assertThat(response.getHeader("Cache-Control")).isEqualTo(SHORT);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/api/stats", "/api/streak", "/api/layout/stats", "/api/langs", "/api/graph",
            "/api/contrib?metric=time", "/api/contrib?metric=both" })
    void cardMissingCodingTimeExpiresSoon(String route) throws Exception {
        reachReserve();

        assertLifetime(route, SHORT);
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = { "ACCEPTED", "UNAUTHORIZED", "TOO_MANY_REQUESTS",
            "SERVICE_UNAVAILABLE" })
    void cardExpiresSoonWhenTheSourceCannotAnswerYet(HttpStatus status) throws Exception {
        wakaStatus = status;

        assertLifetime("/api/layout/stats", SHORT);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/api/stats", "/api/streak", "/api/layout/stats", "/api/langs", "/api/graph",
            "/api/contrib?metric=time", "/api/contrib?metric=both" })
    void profileWithoutWakaTimeDataKeepsTheNormalLifetime(String route) throws Exception {
        wakaStatus = HttpStatus.NOT_FOUND;

        assertLifetime(route, FULL);
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = { "BAD_REQUEST", "FORBIDDEN" })
    void privateProfileKeepsTheNormalLifetime(HttpStatus status) throws Exception {
        wakaStatus = status;

        assertLifetime("/api/layout/stats", FULL);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/api/streak?timeCoded=3h", "/api/graph?show_hours=false", "/api/contrib" })
    void cardThatDoesNotAskForCodingTimeKeepsTheNormalLifetime(String route) throws Exception {
        reachReserve();

        assertLifetime(route, FULL);
    }

    @Test
    void completeCardAndItsFallbackCopyKeepTheNormalLifetime() throws Exception {
        assertThat(card("/api/stats").getContentAsString()).contains(COMMITS, CODING_TIME);
        assertLifetime("/api/stats", FULL);

        caches.getCache(CacheConfig.WAKATIME_ALL_TIME).clear();
        reachReserve();

        assertThat(card("/api/stats").getContentAsString()).contains(COMMITS, CODING_TIME);
        assertLifetime("/api/stats", FULL);
    }

    private void assertLifetime(String route, String cacheControl) throws Exception {
        var response = card(route);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).startsWith("<svg").doesNotContain("Loading", "Error");
        assertThat(response.getHeader("Cache-Control")).isEqualTo(cacheControl);
    }

    private MockHttpServletResponse card(String route) throws Exception {
        var started = client.perform(get(route).param("username", GUEST)).andReturn();
        return client.perform(asyncDispatch(started)).andReturn().getResponse();
    }

    /** From here on the remaining WakaTime budget is the owner's, so calls for a guest are refused. */
    private void reachReserve() {
        for (int i = 0; i < 5; i++) {
            budget.record(UpstreamBudget.Provider.WAKATIME);
        }
    }

    private static String body(String path) {
        return path.endsWith("/summaries")
                ? "{\"data\":[{\"range\":{\"date\":\"2026-06-01\"},\"grand_total\":{\"total_seconds\":7200,\"text\":\"2 hrs\"}}]}"
                : "{\"data\":{\"text\":\"" + CODING_TIME + "\",\"total_seconds\":45240,\"languages\":[]}}";
    }
}
