package com.n33miaz.stats.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

class StatsControllerTimeZoneTest {

    private static final String SAO_PAULO = "America/Sao_Paulo";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-01T01:00:00Z"), ZoneId.of(SAO_PAULO));
    private static final String CONTRIBUTIONS = """
            {"data":{"user":{"contributionsCollection":{"contributionCalendar":{"weeks":[
                {"contributionDays":[{"date":"2026-12-31","contributionCount":23},
                                     {"date":"2027-01-01","contributionCount":37}]}
            ]}}}}}
            """;

    private final List<DateRange> wakaRanges = new ArrayList<>();
    private final ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager();
    private MockMvc client;
    private boolean wakaUnavailable;
    private boolean githubUnavailable;
    private GithubService github;
    private WakaTimeService waka;

    @BeforeEach
    void setUp() {
        WebClient.Builder githubClient = WebClient.builder().exchangeFunction(request ->
                githubUnavailable ? unavailable() : json(CONTRIBUTIONS));
        github = spy(new GithubService(githubClient, "test-token", CLOCK));
        ReflectionTestUtils.setField(github, "webClient", githubClient.build());
        ReflectionTestUtils.setField(github, "cacheManager", caches);
        doReturn(Mono.just(new GithubService.StatsData(1, 2, 3, 4, 5, new GithubService.Rank("A", 50))))
                .when(github).fetchUserStats("demo-user");
        doReturn(Mono.just(List.of())).when(github).fetchTopLanguages("demo-user");

        waka = spy(new WakaTimeService(WebClient.builder().exchangeFunction(request -> {
            var query = UriComponentsBuilder.fromUri(request.url()).build().getQueryParams();
            String end = query.getFirst("end");
            wakaRanges.add(new DateRange(query.getFirst("start"), end));
            return wakaUnavailable ? unavailable()
                    : json("""
                            {"data":[{"range":{"date":"%s"},"grand_total":{"total_seconds":7200,"text":"2 hrs"}}]}
                            """.formatted(end));
        }), CLOCK));
        ReflectionTestUtils.setField(waka, "apiKey", "test-key");
        ReflectionTestUtils.setField(waka, "cacheManager", caches);
        doReturn(Mono.empty()).when(waka).getAllTimeStats("demo-user");
        doReturn(Mono.just(new WakaTimeService.Timed<>(
                new WakaTimeStatsResponse(new WakaTimeStatsResponse.Data(List.of(), List.of(), null)),
                java.time.Instant.now(CLOCK))))
                .when(waka).getWeeklyStats("demo-user");

        StatsController controller = new StatsController();
        ReflectionTestUtils.setField(controller, "clock", CLOCK);
        ReflectionTestUtils.setField(controller, "githubService", github);
        ReflectionTestUtils.setField(controller, "wakaTimeService", waka);
        ReflectionTestUtils.setField(controller, "svgService", new SvgService(CLOCK));
        client = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void graphUsesTheRequestedDateAndKeepsZoneSpecificSummaryCaches() throws Exception {
        String local = getCard("/graph", SAO_PAULO);
        String utc = getCard("/graph", "UTC");

        assertThat(local).contains("text-anchor='end' class='axis-text'>31/12</text>");
        assertThat(utc).contains("text-anchor='end' class='axis-text'>01/01</text>");
        assertThat(getCard("/graph", "Invalid/Zone")).isEqualTo(local);
        assertThat(getCard("/graph", null)).isEqualTo(local);
        assertThat(getCard("/graph", "Europe/Lisbon")).isEqualTo(utc);
        assertThat(wakaRanges).containsExactly(new DateRange("2026-12-24", "2026-12-31"),
                new DateRange("2026-12-25", "2027-01-01"), new DateRange("2026-12-25", "2027-01-01"));

        caches.getCache(CacheConfig.WAKATIME_SUMMARY).clear();
        wakaUnavailable = true;
        assertThat(getCard("/graph", "UTC")).isEqualTo(utc);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/streak", "/layout/stats" })
    void streakCardsUseTheRequestedDayAndYear(String route) throws Exception {
        String local = getCard(route, SAO_PAULO);
        String utc = getCard(route, "UTC");

        assertThat(local).contains(">23</text>").doesNotContain(">37</text>");
        assertThat(utc).contains(">37</text>").doesNotContain(">23</text>");
        assertThat(getCard(route, "Invalid/Zone")).isEqualTo(local);
        assertThat(wakaRanges).containsExactly(new DateRange("2026-12-31", "2026-12-31"),
                new DateRange("2027-01-01", "2027-01-01"));
    }

    @Test
    void staleDataStaysAvailableAfterTheDayChanges() {
        var today = ZonedDateTime.now(CLOCK);
        var tomorrow = today.plusDays(1);
        var summary = waka.getDailySummaries("demo-user", 7, today).block();
        var streak = github.fetchStreakStats("demo-user", today).block();

        wakaUnavailable = true;
        githubUnavailable = true;

        assertThat(waka.getDailySummaries("demo-user", 7, tomorrow).block()).isEqualTo(summary);
        assertThat(github.fetchStreakStats("demo-user", tomorrow).block()).isEqualTo(streak);
        var otherZone = today.withZoneSameInstant(ZoneId.of("UTC"));
        assertThat(waka.getDailySummaries("demo-user", 7, otherZone).block().data()).isNull();
        assertThat(github.fetchStreakStats("demo-user", otherZone).block()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = { "/stats", "/langs" })
    void upstreamAggregatesAreTheSameInAnyTimeZone(String route) throws Exception {
        assertThat(getCard(route, "UTC")).startsWith("<svg").isEqualTo(getCard(route, SAO_PAULO));
    }

    private String getCard(String route, String zone) throws Exception {
        var request = get("/api" + route).param("username", "demo-user");
        if (zone != null) {
            request.param("tz", zone);
        }
        var result = client.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = client.perform(asyncDispatch(result)).andReturn();
        }
        status().isOk().match(result);
        return result.getResponse().getContentAsString();
    }

    private static Mono<ClientResponse> unavailable() {
        return Mono.just(ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build());
    }

    private static Mono<ClientResponse> json(String body) {
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE).body(body).build());
    }

    private record DateRange(String start, String end) {
    }
}
