package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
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
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=graph-hours-test", excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ SvgService.class, ClockConfig.class, HttpCacheConfig.class })
class StatsControllerGraphHoursTest {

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
        when(githubService.fetchContributions(anyString()))
                .thenReturn(Mono.just(new GithubContributionResponse(null)));
        when(wakaTimeService.getDailySummaries(eq("demo"), eq(7), any()))
                .thenReturn(Mono.just(new WakaTimeService.Timed<>(new WakaTimeSummaryResponse(List.of()), java.time.Instant.now())));
    }

    private String graph(String... params) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/graph").param("username", "demo");
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse().getContentAsString();
    }

    @Test
    void hoursAreShownByDefault() throws Exception {
        String out = graph();

        verify(wakaTimeService).getDailySummaries(eq("demo"), eq(7), any());
        assertTrue(out.contains("Coding Time"), out);
        assertTrue(out.contains("stroke=\"#39d353\""), out);
    }

    @Test
    void hiddenHoursNeverCallWakaTime() throws Exception {
        String out = graph("show_hours", "false");

        verifyNoInteractions(wakaTimeService);
        assertTrue(out.contains("My Profile Commits"), out);
        assertFalse(out.contains("Coding Time"), out);
        assertFalse(out.contains("39d353"), out);
    }

    @Test
    void hoursColourComesFromTheRequest() throws Exception {
        String out = graph("hours_color", "ff0000", "theme", "dracula");

        assertTrue(out.contains("stroke=\"#ff0000\""), out);
        assertFalse(out.contains("39d353"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "zzz", "12345", "fff\" onmouseover=\"alert(1)", "" })
    void invalidHoursColourFallsBackToGreen(String colour) throws Exception {
        String out = graph("hours_color", colour);

        assertTrue(out.contains("stroke=\"#39d353\""), out);
        assertFalse(out.contains("onmouseover"), out);
    }
}
