package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.List;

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
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.LastFmService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=focus-test", excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ SvgService.class, ClockConfig.class, HttpCacheConfig.class })
class StatsControllerFocusTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    GithubService githubService;
    @MockitoBean
    WakaTimeService wakaTimeService;
    @MockitoBean
    LastFmService lastFmService;
    @MockitoBean
    BadgeService badgeService;
    @MockitoBean
    TypingService typingService;
    @MockitoBean
    ShowcaseCatalog showcaseCatalog;

    @BeforeEach
    void stubServices() {
        when(githubService.fetchTopLanguages(anyString())).thenReturn(Mono.just(List.of()));
        when(wakaTimeService.getWeeklyStats(anyString())).thenReturn(Mono.just(new WakaTimeService.Timed<>(new WakaTimeStatsResponse(
                new WakaTimeStatsResponse.Data(List.of(
                        new WakaTimeStatsResponse.Item("TypeScript", 60, "6 hrs"),
                        new WakaTimeStatsResponse.Item("PowerShell", 40, "4 hrs")), List.of(), null)), Instant.now())));
    }

    private String card(String focus) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/langs").param("username", "demo");
        if (focus != null) {
            request.param("focus", focus);
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse().getContentAsString();
    }

    private static void assertPerLanguage(String svg) {
        assertTrue(svg.contains(">TypeScript</text>"), svg);
        assertTrue(svg.contains(">PowerShell</text>"), svg);
        assertFalse(svg.contains(">Web</text>"), svg);
        assertFalse(svg.contains(">Scripts</text>"), svg);
    }

    @Test
    void missingFocusRendersOneRowPerLanguage() throws Exception {
        assertPerLanguage(card(null));
    }

    @Test
    void unknownFocusRendersOneRowPerLanguage() throws Exception {
        assertPerLanguage(card("nonsense"));
    }

    @Test
    void explicitGroupedFocusStillGroups() throws Exception {
        String svg = card("grouped");

        assertTrue(svg.contains(">Web</text>"), svg);
        assertTrue(svg.contains(">Scripts</text>"), svg);
        assertFalse(svg.contains(">TypeScript</text>"), svg);
    }
}
