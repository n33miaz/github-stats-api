package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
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

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=cache-test", excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ HttpCacheConfig.class, ClockConfig.class })
class StatsControllerCacheTest {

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
        when(svgService.generateProjectBanner(anyString(), anyString(), anyString(), any(), anyString(), anyString()))
                .thenReturn(SVG);
        when(svgService.generateStandaloneBadge(anyString(), anyString(), any(), any())).thenReturn(SVG);
        when(badgeService.getIconBase64(anyString())).thenReturn(Mono.just("aWNvbg=="));
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.just(mock(GithubService.StatsData.class)));
        when(wakaTimeService.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(svgService.generateStatsCard(any(), any(), anyBoolean(), any())).thenReturn(SVG);
        when(musicService.profileUrl(anyString())).thenReturn("https://music.example.test/demo/");
        when(musicService.getDashboardData(anyString(), anyString()))
                .thenReturn(Mono.just(mock(LastFmService.MusicDashboardData.class)));
        when(svgService.generateMusicDashboard(any(), any(), anyBoolean(), anyString(), anyString()))
                .thenReturn(SVG);
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            return mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }

    private MockHttpServletRequestBuilder music() {
        return get("/api/music").param("user", "demo");
    }

    @Test
    void musicCardCachesForFiveMinutes() throws Exception {
        assertEquals("public, max-age=300", perform(music()).getResponse().getHeader("Cache-Control"));
    }

    @Test
    void statsCardCachesForOneHour() throws Exception {
        MvcResult result = perform(get("/api/stats").param("username", "demo"));
        assertEquals("public, max-age=3600", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void badgeCardCachesForOneDay() throws Exception {
        MvcResult result = perform(get("/api/badge").param("icon", "java"));
        assertEquals("public, max-age=86400", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void otherCardsCacheForOneHour() throws Exception {
        MvcResult result = perform(get("/api/banner"));
        assertEquals("public, max-age=3600", result.getResponse().getHeader("Cache-Control"));
    }

    @Test
    void answersWithStrongEtagAndBody() throws Exception {
        MvcResult result = perform(music());
        String etag = result.getResponse().getHeader("ETag");

        assertNotNull(etag);
        assertTrue(etag.startsWith("\"") && etag.endsWith("\""), "ETag must be strong: " + etag);
        assertEquals(200, result.getResponse().getStatus());
        assertEquals(SVG, result.getResponse().getContentAsString());
    }

    @Test
    void answersNotModifiedWhenIfNoneMatchMatches() throws Exception {
        String etag = perform(music()).getResponse().getHeader("ETag");

        MvcResult result = perform(music().header("If-None-Match", etag));

        assertEquals(304, result.getResponse().getStatus());
        assertEquals("", result.getResponse().getContentAsString());
        assertEquals(etag, result.getResponse().getHeader("ETag"));
    }

    @Test
    void answersFullBodyWhenIfNoneMatchDiffers() throws Exception {
        MvcResult result = perform(music().header("If-None-Match", "\"stale\""));

        assertEquals(200, result.getResponse().getStatus());
        assertEquals(SVG, result.getResponse().getContentAsString());
    }

    @Test
    void etagChangesWhenTheBodyChanges() throws Exception {
        String first = perform(music()).getResponse().getHeader("ETag");
        when(svgService.generateMusicDashboard(any(), any(), anyBoolean(), anyString(), anyString()))
                .thenReturn("<svg>other</svg>");

        MvcResult result = perform(music().header("If-None-Match", first));

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(!first.equals(result.getResponse().getHeader("ETag")));
    }
}
