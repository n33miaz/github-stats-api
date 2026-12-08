package com.n33miaz.stats.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.n33miaz.stats.config.HttpCacheConfig;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import com.n33miaz.stats.limit.UsageLimitExceededException;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=limit-test", excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ HttpCacheConfig.class, com.n33miaz.stats.config.ClockConfig.class })
class StatsControllerUsageLimitTest {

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
    ShowcaseCatalog showcaseCatalog;

    @Test
    void limitedRequesterGets429WithRetryAfter() throws Exception {
        when(githubService.fetchUserStats(anyString())).thenThrow(new UsageLimitExceededException(37));

        mockMvc.perform(get("/api/stats").param("username", "guest-demo"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "37"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("37")));
    }

    @Test
    void limitedMusicRequesterGets429() throws Exception {
        when(musicService.getDashboardData(anyString(), anyString())).thenThrow(new UsageLimitExceededException(5));

        mockMvc.perform(get("/api/music").param("user", "guest-demo"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "5"));
    }

    @Test
    void combinedStatsWithoutDataAnswersTheLoadingCard() throws Exception {
        when(githubService.fetchUserStats(anyString())).thenReturn(Mono.empty());
        when(githubService.fetchStreakStats(anyString(), any())).thenReturn(Mono.empty());
        when(wakaTimeService.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(wakaTimeService.getDailySummaries(anyString(), anyInt(), any())).thenReturn(Mono.empty());
        when(svgService.generateLoadingCard(anyString(), anyInt(), anyInt(), any(), anyBoolean()))
                .thenReturn("<svg>loading</svg>");

        var started = mockMvc.perform(get("/api/layout/stats").param("username", "guest-demo")).andReturn();

        mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().string("<svg>loading</svg>"));
    }
}
