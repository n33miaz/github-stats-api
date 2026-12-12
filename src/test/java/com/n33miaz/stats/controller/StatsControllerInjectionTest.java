package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.service.ShowcaseCatalog.RepoRef;
import com.n33miaz.stats.service.ShowcaseCatalog.Showcase;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = { "spring.config.name=injection-test",
        "stats.allowed-users=n33miaz,x\"><script>alert(1)</script>" })
@org.springframework.context.annotation.Import({ com.n33miaz.stats.config.HttpCacheConfig.class,
        com.n33miaz.stats.config.ClockConfig.class,
        com.n33miaz.stats.limit.AllowedUsers.class })
class StatsControllerInjectionTest {

    private static final String PAYLOAD = "fff\" onmouseover=\"alert(1)";
    private static final String BREAKOUT = "x\"><script>alert(1)</script>";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ShowcaseCatalog catalog;
    @MockitoBean
    private GithubService github;
    @MockitoBean
    private WakaTimeService waka;
    @MockitoBean
    private MusicService musicService;
    @MockitoBean
    private BadgeService badges;
    @MockitoBean
    private TypingService typing;

    @org.springframework.boot.test.context.TestConfiguration
    static class Config {
        @org.springframework.context.annotation.Bean
        SvgService svgService() {
            return new SvgService(java.time.Clock.systemUTC());
        }
    }

    @BeforeEach
    void setUp() {
        when(catalog.find(any())).thenReturn(Optional.of(new Showcase("demo", null,
                List.of(new RepoRef("acme", "pin-one")))));
        when(github.fetchRepository(anyString(), anyString())).thenReturn(Mono.just(
                new GithubResponse.Repository("demo", "Demo", 1, 1, null, null)));
        when(github.fetchUserStats(anyString())).thenReturn(Mono.just(
                new GithubService.StatsData(1, 1, 1, 1, 1, new GithubService.Rank("A", 50))));
        when(github.fetchStreakStats(anyString(), any())).thenReturn(Mono.just(
                new StreakStatsDto(1, 1, "range", 1, "range")));
        when(github.fetchTopLanguages(anyString())).thenReturn(Mono.just(List.of()));
        when(github.fetchContributions(anyString())).thenReturn(Mono.empty());
        when(waka.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(waka.getDailySummaries(anyString(), anyInt(), any())).thenReturn(Mono.empty());
        when(waka.getWeeklyStats(anyString())).thenReturn(Mono.just(
                new WakaTimeService.Timed<>(new WakaTimeStatsResponse(new WakaTimeStatsResponse.Data(List.of(), List.of(), null)),
                        java.time.Instant.now())));
        when(musicService.getDashboardData(anyString(), anyString())).thenReturn(Mono.empty());
        when(badges.getIconBase64(anyString())).thenReturn(Mono.just(""));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        status().isOk().match(result);
        String out = result.getResponse().getContentAsString();
        assertTrue(out.startsWith("<svg"), out);
        return out;
    }

    @ParameterizedTest
    @ValueSource(strings = { "/api/pin", "/api/layout/pins", "/api/layout/showcase", "/api/banner", "/api/stats",
            "/api/streak", "/api/layout/stats", "/api/badge", "/api/layout/badges", "/api/langs", "/api/graph",
            "/api/music" })
    void invalidColoursNeverReachTheSvg(String route) throws Exception {
        MockHttpServletRequestBuilder request = get(route)
                .param("username", "n33miaz").param("user", "n33miaz")
                .param("repo", "demo").param("repo1", "a").param("repo2", "b").param("repo3", "c")
                .param("icon", "java").param("icons", "java");
        for (String name : List.of("title_color", "icon_color", "text_color", "bg_color", "border_color", "ring",
                "fire", "currStreakNum", "sideNums", "sideLabels", "dates", "hours_color")) {
            request.param(name, PAYLOAD);
        }
        com.n33miaz.stats.theme.ElementColors.all().forEach(element -> request.param(element.name(), PAYLOAD));

        String out = body(request);

        assertFalse(out.contains("onmouseover"), out);
    }

    @Test
    void invalidColourFallsBackToTheTheme() throws Exception {
        String out = body(get("/api/layout/showcase").param("theme", "dracula").param("bg_color", PAYLOAD));

        assertFalse(out.contains("onmouseover"), out);
        assertTrue(out.contains("fill=\"#282a36\""), out);
    }

    @Test
    void validColourIsStillApplied() throws Exception {
        String out = body(get("/api/pin").param("username", "n33miaz").param("repo", "demo")
                .param("bg_color", "AbC123"));

        assertTrue(out.contains("fill=\"#AbC123\""), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "12345", "1234567" })
    void colourWithAnImpossibleLengthKeepsTheTheme(String colour) throws Exception {
        String out = body(get("/api/pin").param("username", "n33miaz").param("repo", "demo")
                .param("theme", "dracula").param("bg_color", colour));

        assertTrue(out.contains("fill=\"#282a36\""), out);
    }

    @Test
    void manualCodingTimeIsEscaped() throws Exception {
        String out = body(get("/api/streak").param("username", "n33miaz").param("timeCoded", BREAKOUT));

        assertFalse(out.contains("<script>"), out);
        assertTrue(out.contains("&lt;script&gt;"), out);
    }

    @Test
    void badgeLinkCannotLeaveTheHrefAttribute() throws Exception {
        String out = body(get("/api/badge").param("icon", "java").param("link", "https://example.com/" + BREAKOUT));

        assertFalse(out.contains("<script>"), out);
        assertTrue(out.contains("<a href=\"https://example.com/x&quot;&gt;"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "javascript:alert(1)", " JavaScript:alert(1)", "data:text/html,x" })
    void badgeDropsScriptableLinkSchemes(String link) throws Exception {
        String out = body(get("/api/badge").param("icon", "java").param("link", link));

        assertFalse(out.contains("<a "), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://example.com/a?b=1&c=2", "mailto:someone@example.com" })
    void badgeKeepsWebAndMailLinks(String link) throws Exception {
        String out = body(get("/api/badge").param("icon", "java").param("link", link));

        assertTrue(out.contains("<a href=\"" + link.replace("&", "&amp;") + "\""), out);
    }

    @Test
    void wakaUserIsEscapedInTheLanguageCardLink() throws Exception {
        String out = body(get("/api/langs").param("username", "n33miaz").param("waka_user", BREAKOUT));

        assertFalse(out.contains("<script>"), out);
        assertTrue(out.contains("wakatime.com/@x&quot;"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "/api/stats", "/api/streak", "/api/layout/stats", "/api/langs", "/api/graph" })
    void disallowedWakaUserNeverReachesWakaTime(String route) throws Exception {
        for (String wakaUser : List.of("current", "someone-else")) {
            String out = body(get(route).param("username", "n33miaz").param("waka_user", wakaUser));

            assertTrue(out.contains("Access Restricted"), out);
        }

        verifyNoInteractions(waka);
    }

    @Test
    void repositoryNameIsEscapedInTheCombinedPinLink() throws Exception {
        String out = body(get("/api/layout/pins").param("username", "n33miaz").param("repo1", BREAKOUT)
                .param("repo2", "b").param("repo3", "c"));

        assertFalse(out.contains("<script>"), out);
    }

    @Test
    void loadingCardMessageIsEscaped() {
        // Test the SvgService.generateLoadingCard method directly
        com.n33miaz.stats.service.SvgService svgService = new com.n33miaz.stats.service.SvgService(java.time.Clock.systemUTC());
        Map<String, String> colors = Map.of("text_color", "434d58", "bg_color", "fffefe",
                "border_color", "e4e2e2", "title_color", "2f80ed");
        String payload = "x\"><script>alert(1)</script>";
        String out = svgService.generateLoadingCard(payload, 400, 100, colors, false);

        assertFalse(out.contains("<script>"), out);
        assertTrue(out.contains("&lt;script&gt;"), out);
    }
}
