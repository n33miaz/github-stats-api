package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.n33miaz.stats.config.ClockConfig;
import com.n33miaz.stats.config.HttpCacheConfig;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = ContribController.class, properties = { "spring.config.name=contrib-test",
        "stats.allowed-users=demo-user" })
@Import({ HttpCacheConfig.class, ClockConfig.class, ContribService.class,
        com.n33miaz.stats.limit.AllowedUsers.class })
class ContribControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    GithubService githubService;
    @MockitoBean
    WakaTimeService wakaTimeService;
    @MockitoBean
    SvgService svgService;

    @MockitoBean
    Clock clock;

    @BeforeEach
    void stubServices() {
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(Instant.parse("2026-11-28T12:00:00Z"));
        var day = new GithubContributionResponse.ContributionDay("2026-11-28", 3, "#ebedf0");
        var calendar = new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(
                                List.of(new GithubContributionResponse.Week(List.of(day))))))));
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.just(calendar));
        var summary = new WakaTimeSummaryResponse(List.of(new WakaTimeSummaryResponse.Summary(
                new WakaTimeSummaryResponse.GrandTotal(5400.0, "1 hr 30 mins"),
                new WakaTimeSummaryResponse.Range("2026-11-28"))));
        var timed = new WakaTimeService.Timed<>(summary, clock.instant());
        when(wakaTimeService.getDailySummaries(anyString(), anyInt())).thenReturn(Mono.just(timed));
        when(svgService.generateLoadingCard(anyString(), anyInt(), anyInt(), anyMap(), anyBoolean()))
                .thenReturn("<svg>loading</svg>");
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            return mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }

    @Test
    void rendersSnakeGridWithStatsMaxAge() throws Exception {
        MvcResult result = perform(get("/api/contrib").param("username", "demo-user"));
        String body = result.getResponse().getContentAsString();

        assertEquals("public, max-age=3600", result.getResponse().getHeader("Cache-Control"));
        assertEquals("image/svg+xml", result.getResponse().getContentType());
        assertTrue(body.contains("<animateMotion"), body);
        assertTrue(body.contains(">3 contributions in the last year<"), body);
        verify(wakaTimeService, never()).getDailySummaries(anyString(), anyInt());
    }

    @Test
    void timeMetricReadsOnlyWakaTimeWithConfiguredWindow() throws Exception {
        String body = perform(get("/api/contrib").param("username", "demo-user").param("metric", "time")
                .param("animation", "none")).getResponse().getContentAsString();

        assertTrue(body.contains(">1h 30m coded in the last 7 days<"), body);
        verify(wakaTimeService).getDailySummaries("demo-user", 7);
        verify(githubService, never()).fetchContributions(anyString());
    }

    @Test
    void staleSummaryShowsItsDateBelowTheGridCaption() throws Exception {
        when(wakaTimeService.dataAgeNotice(any())).thenReturn("data from 2026-11-26");
        when(svgService.withFootnote(anyString(), anyString(), anyMap())).thenCallRealMethod();
        String svg = perform(get("/api/contrib").param("username", "demo-user").param("metric", "both"))
                .getResponse().getContentAsString();

        assertTrue(svg.contains("data from 2026-11-26"));
        assertTrue(svg.contains("1h 30m coded in the last 7 days"));
        assertTrue(svg.contains("viewBox=\"0 0 759 153\""), "reserve a line below the caption");
    }

    @Test
    void timeMetricCacheExpiresWhenTheSummaryBecomesStale() throws Exception {
        when(wakaTimeService.timeUntilStale(any())).thenReturn(Duration.ofSeconds(45));
        MvcResult result = perform(get("/api/contrib").param("username", "demo-user").param("metric", "time"));

        assertEquals("public, max-age=45", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void unsupportedWindowFallsBackToSevenDays() throws Exception {
        perform(get("/api/contrib").param("username", "demo-user").param("metric", "both").param("days", "365"));
        verify(wakaTimeService).getDailySummaries("demo-user", 7);
    }

    @Test
    void lightThemeUsesLightLevelsAndInvalidColoursAreIgnored() throws Exception {
        String body = perform(get("/api/contrib").param("username", "demo-user").param("theme", "light")
                .param("animation", "none").param("levels", "abcdef,\"/><script>,x")
                .param("bg_color", "\"/><script>")).getResponse().getContentAsString();

        assertTrue(body.contains("fill=\"#abcdef\""), body);
        assertTrue(body.contains("fill=\"#" + ContribService.LIGHT_LEVELS.get(4) + "\""), body);
        assertTrue(body.contains("fill=\"#fffefe\""), body);
        assertTrue(!body.contains("<script"), body);
    }

    @Test
    void missingCalendarAnswersShortLivedLoadingCard() throws Exception {
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.empty());
        MvcResult result = perform(get("/api/contrib").param("username", "demo-user"));
        assertEquals("public, max-age=5", result.getResponse().getHeader("Cache-Control"));
        assertEquals("<svg>loading</svg>", result.getResponse().getContentAsString());
    }

    @Test
    void otherUsersAreRestricted() throws Exception {
        MvcResult result = perform(get("/api/contrib").param("username", "someone-else"));
        assertTrue(result.getResponse().getContentAsString().contains("Access Restricted"));
        verify(githubService, never()).fetchContributions(anyString());
    }
}
