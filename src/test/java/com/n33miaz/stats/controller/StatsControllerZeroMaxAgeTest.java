package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.n33miaz.stats.config.ClockConfig;
import com.n33miaz.stats.config.HttpCacheConfig;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.LastFmService;
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

@WebMvcTest(controllers = StatsController.class, properties = {
        "spring.config.name=cache-test",
        "cards.cache.max-age.music=0",
        "cards.cache.max-age.stats=-30"
}, excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ HttpCacheConfig.class, ClockConfig.class })
class StatsControllerZeroMaxAgeTest {

    private static final String SVG = "<svg>card</svg>";

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    SvgService svgService;
    @MockitoBean
    GithubService githubService;
    @MockitoBean
    WakaTimeService wakaTimeService;
    @MockitoBean
    MusicService musicService;
    @MockitoBean
    BadgeService badgeService;
    @MockitoBean
    TypingService typingService;
    @MockitoBean
    com.n33miaz.stats.service.ShowcaseCatalog showcaseCatalog;

    @BeforeEach
    void stubServices() {
        when(svgService.generateTestSvg(anyString())).thenReturn(SVG);
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(mock(GithubService.StatsData.class)));
        when(wakaTimeService.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(svgService.generateStatsCard(any(), any(), anyBoolean(), any())).thenReturn(SVG);
        when(musicService.getDashboardData(anyString(), anyString()))
                .thenReturn(Mono.just(mock(LastFmService.MusicDashboardData.class)));
        when(svgService.generateMusicDashboard(any(), any(), anyBoolean(), anyString(), anyString()))
                .thenReturn(SVG);
        when(svgService.generateLoadingCard(anyString(), anyInt(), anyInt(), any(), anyBoolean()))
                .thenReturn(SVG);
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            return mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }

    @Test
    void zeroMaxAgeIsSentAsPublicMaxAgeZero() throws Exception {
        MvcResult result = perform(get("/api/music").param("user", "demo"));
        assertEquals("public, max-age=0", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void negativeMaxAgeIsSentAsPublicMaxAgeZero() throws Exception {
        MvcResult result = perform(get("/api/stats").param("username", "demo"));
        assertEquals("public, max-age=0", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void testEndpointKeepsNoCache() throws Exception {
        MvcResult result = perform(get("/api/test"));
        assertEquals("no-cache", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void loadingPlaceholderKeepsFiveSeconds() throws Exception {
        when(musicService.getDashboardData(anyString(), anyString())).thenReturn(Mono.empty());
        MvcResult result = perform(get("/api/music").param("user", "demo"));
        assertEquals("public, max-age=5", result.getResponse().getHeader("Cache-Control"));
    }
}
