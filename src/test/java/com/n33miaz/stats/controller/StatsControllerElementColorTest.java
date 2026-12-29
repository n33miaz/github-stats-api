package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.theme.ElementColors;
import com.n33miaz.stats.theme.Themes;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=element-color-test")
@Import({ com.n33miaz.stats.config.HttpCacheConfig.class, com.n33miaz.stats.config.OpenApiConfig.class,
        com.n33miaz.stats.config.ClockConfig.class, com.n33miaz.stats.limit.AllowedUsers.class })
@ImportAutoConfiguration({ org.springdoc.core.configuration.SpringDocConfiguration.class,
        org.springdoc.core.properties.SpringDocConfigProperties.class,
        org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration.class })
class StatsControllerElementColorTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ShowcaseCatalog catalog;
    @MockitoBean
    private GithubService github;
    @MockitoBean
    private WakaTimeService waka;
    @MockitoBean
    private MusicService music;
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
        when(github.fetchUserStats(anyString())).thenReturn(Mono.just(
                new GithubService.StatsData(1, 1, 1, 1, 1, new GithubService.Rank("A", 50))));
        when(github.fetchStreakStats(anyString(), any()))
                .thenReturn(Mono.just(new StreakStatsDto(1, 1, "r", 1, "r")));
        when(waka.getAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(waka.getDailySummaries(anyString(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(Mono.empty());
        when(waka.getDailySummaries(anyString(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn(Mono.empty());
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse().getContentAsString();
    }

    @Test
    void bannerReadsElementColoursFromTheQuery() throws Exception {
        String out = body(get("/api/banner").param("arrow_color", "abcde1"));

        assertTrue(out.contains("stroke: #abcde1;"), out);
    }

    @Test
    void invalidElementColoursKeepTheDefaultOutput() throws Exception {
        MockHttpServletRequestBuilder request = get("/api/banner");
        ElementColors.all().forEach(e -> request.param(e.name(), "fff\" onload=\"x"));

        assertEquals(body(get("/api/banner")), body(request));
    }

    @Test
    void presetSetsElementColoursAndTheQueryOverridesIt() throws Exception {
        try (MockedStatic<Themes> themes = mockStatic(Themes.class)) {
            themes.when(() -> Themes.colors(any())).thenReturn(
                    Map.of("arrow_color", "abcde1", "logo_color", "abcde2"));

            String out = body(get("/api/banner").param("theme", "custom").param("logo_color", "abcde3"));

            assertTrue(out.contains("stroke: #abcde1;"), out);
            assertTrue(out.contains("fill=\"#abcde3\" fill-opacity=\"0.15\""), out);
            assertFalse(out.contains("abcde2"), out);
        }
    }

    @Test
    void combinedLayoutPrefersExplicitElementColoursOverTitleAndText() throws Exception {
        String out = body(get("/api/layout/stats").param("username", "n33miaz")
                .param("title_color", "111111").param("text_color", "222222")
                .param("ring", "abcde1").param("fire", "abcde2").param("currStreakNum", "abcde3")
                .param("sideNums", "abcde4").param("dates", "abcde5"));

        assertEquals(2, out.split("stroke=\"#abcde1\" stroke-width=\"6\"", -1).length - 1, out);
        assertEquals(2, out.split("stroke=\"#abcde1\" stroke-width=\"4\"", -1).length - 1, out);
        for (String color : List.of("abcde2", "abcde3", "abcde4", "abcde5")) {
            assertTrue(out.contains("fill=\"#" + color + "\""), color);
        }
    }

    @Test
    void apiDocumentationListsEveryElementColour() throws Exception {
        JsonNode paths = new ObjectMapper().readTree(body(get("/v3/api-docs"))).get("paths");

        for (ElementColors.Element element : ElementColors.all()) {
            for (String route : element.routes()) {
                assertTrue(paths.has("/api/" + route), route);
                assertEquals(1, names(paths, route).stream().filter(element.name()::equals).count(),
                        element.name() + " on " + route);
            }
        }
        assertFalse(names(paths, "banner").contains("query"));
        assertFalse(names(paths, "banner").contains("ring"));
    }

    private static List<String> names(JsonNode paths, String route) {
        List<JsonNode> parameters = new ArrayList<>();
        paths.get("/api/" + route).get("get").get("parameters").forEach(parameters::add);
        return parameters.stream().map(p -> p.get("name").asText()).collect(Collectors.toList());
    }
}
