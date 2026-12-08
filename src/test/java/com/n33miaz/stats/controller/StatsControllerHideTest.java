package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=focus-test", excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = UserRestrictionFilter.class))
@Import({ SvgService.class, ClockConfig.class, HttpCacheConfig.class })
class StatsControllerHideTest {

    @Autowired
    MockMvc mockMvc;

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

    @BeforeEach
    void stubServices() {
        when(githubService.fetchTopLanguages(anyString())).thenReturn(Mono.just(List.of()));
        when(wakaTimeService.getWeeklyStats(anyString())).thenReturn(Mono.just(new WakaTimeService.Timed<>(new WakaTimeStatsResponse(
                new WakaTimeStatsResponse.Data(List.of(
                        new WakaTimeStatsResponse.Item("Java", 30, "3 hrs"),
                        new WakaTimeStatsResponse.Item("Python", 10, "1 hr"),
                        new WakaTimeStatsResponse.Item("PowerShell", 20, "2 hrs"),
                        new WakaTimeStatsResponse.Item("Markdown", 30, "3 hrs"),
                        new WakaTimeStatsResponse.Item("JSON", 10, "1 hr")), List.of(), null)), Instant.now())));
    }

    private String card(String hide) throws Exception {
        return card(hide, null, null);
    }

    private String card(String hide, String focus, String top) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/langs").param("username", "demo");
        if (hide != null) {
            request.param("hide", hide);
        }
        if (focus != null) {
            request.param("focus", focus);
        }
        if (top != null) {
            request.param("focus_top", top);
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse().getContentAsString();
    }

    /** Legend of the weekly focus as "name=time" pairs, in display order. */
    private static List<String> legend(String svg) {
        Matcher row = Pattern.compile(
                ">([^<>]+)</text>\\s*<text x=\"160\"[^>]*>([^<>]+)</text>").matcher(svg);
        List<String> rows = new ArrayList<>();
        while (row.find()) {
            rows.add(row.group(1) + "=" + row.group(2));
        }
        return rows;
    }

    @Test
    void defaultShowsTheRealSplitWithoutHidingOrRedistributing() throws Exception {
        assertEquals(List.of("Java=3 hrs", "Markdown=3 hrs", "PowerShell=2 hrs", "Python=1 hrs", "JSON=1 hrs"),
                legend(card(null)));
    }

    @Test
    void hiddenLanguagesJoinTheOtherRowInRealMode() throws Exception {
        assertEquals(List.of("Java=3 hrs", "Python=1 hrs", "JSON=1 hrs", "Other=5 hrs"),
                legend(card("PowerShell,Markdown")));
    }

    @Test
    void focusTopMovesTheRestIntoTheOtherRow() throws Exception {
        assertEquals(List.of("Java=3 hrs", "Markdown=3 hrs", "Other=4 hrs"), legend(card(null, null, "2")));
    }

    @Test
    void timeModeStillHandsHiddenTimeToTheOthers() throws Exception {
        // 10 hrs in, 10 hrs out: the 6 hrs hidden or ignored are split 3:1.
        assertEquals(List.of("Java=7 hrs 30 mins", "Python=2 hrs 30 mins"),
                legend(card("PowerShell,Markdown", "time", null)));
    }

    @Test
    void timeModeWithEmptyHideShowsEveryLanguage() throws Exception {
        // Markdown keeps 30% of its share again; JSON stays ignored.
        assertEquals(List.of("Java=4 hrs 33 mins", "PowerShell=3 hrs 2 mins", "Python=1 hrs 31 mins",
                "Markdown=54 mins"), legend(card("", "time", null)));
    }

    @Test
    void timeModeHideParameterReplacesTheDefaultList() throws Exception {
        assertEquals(List.of("Java=5 hrs 27 mins", "PowerShell=3 hrs 38 mins", "Markdown=54 mins"),
                legend(card("python", "time", null)));
    }

    private String raw(String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/langs?username=demo&" + query)).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse().getContentAsString();
    }

    @Test
    void borderIsOffByDefaultAndOnWithTheChosenColour() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(raw("x=1").contains("stroke-opacity=\"0\""));
        String bordered = raw("border=true&border_color=ff0000");
        org.junit.jupiter.api.Assertions.assertTrue(bordered.contains("stroke=\"#ff0000\" stroke-opacity=\"1\""));
        org.junit.jupiter.api.Assertions.assertTrue(raw("border_color=00ff00").contains("stroke=\"#00ff00\" stroke-opacity=\"1\""));
        org.junit.jupiter.api.Assertions.assertTrue(raw("hide_border=true&border_color=00ff00").contains("stroke-opacity=\"0\""));
    }

    @Test
    void styleParameterReachesTheServedCard() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(raw("x=1").contains("url(#cs-tex)"));
        org.junit.jupiter.api.Assertions.assertFalse(raw("style=classic").contains("url(#cs-tex)"));
        org.junit.jupiter.api.Assertions.assertTrue(raw("style=glass").contains("<radialGradient id=\"cs-tex\""));
    }
}
