package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.n33miaz.stats.dto.GithubResponse;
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
@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=showcase-test")
@org.springframework.context.annotation.Import({ com.n33miaz.stats.config.HttpCacheConfig.class,
        com.n33miaz.stats.config.ClockConfig.class,
        com.n33miaz.stats.limit.AllowedUsers.class })
class StatsControllerShowcaseTest {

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

    // The real renderer is used so that the merged output is checked.
    @org.springframework.boot.test.context.TestConfiguration
    static class Config {
        @org.springframework.context.annotation.Bean
        SvgService svgService() {
            return new SvgService(java.time.Clock.systemUTC());
        }
    }

    private static GithubResponse.Repository repo(String name) {
        return new GithubResponse.Repository(name, "Demo " + name, 3, 1,
                new GithubResponse.PrimaryLanguage("Java", "#b07219"), null);
    }

    @BeforeEach
    void setUp() {
        when(catalog.find("demo")).thenReturn(Optional.of(new Showcase("demo", new RepoRef("acme", "demo-app"),
                List.of(new RepoRef("acme", "pin-one"), new RepoRef("acme", "pin-two")))));
        when(catalog.find("nope")).thenReturn(Optional.empty());
        when(github.fetchRepository(anyString(), anyString()))
                .thenAnswer(i -> Mono.just(repo(i.getArgument(1))));
    }

    private ResultActions dispatch(String url) throws Exception {
        MvcResult started = mockMvc.perform(get(url)).andExpect(request().asyncStarted()).andReturn();
        return mockMvc.perform(asyncDispatch(started));
    }

    private String body(String url) throws Exception {
        return dispatch(url).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void presetRendersBannerAndPinsInOneRow() throws Exception {
        String out = body("/api/layout/showcase?project=demo&layout=row&width=800");

        assertTrue(out.startsWith("<svg width=\"800\""), out);
        // banner link first, then both pins, each in its own viewport
        int banner = out.indexOf("https://github.com/acme/demo-app");
        int pin1 = out.indexOf("https://github.com/acme/pin-one");
        int pin2 = out.indexOf("https://github.com/acme/pin-two");
        assertTrue(banner >= 0 && banner < pin1 && pin1 < pin2, "banner, pin-one, pin-two in order");
        assertTrue(out.contains("pin-one") && out.contains("pin-two"));
        assertEquals(3, out.split("target=\"_blank\"><svg x=", -1).length - 1, "banner and two pins");
    }

    @Test
    void everyPinIsAdmittedOnTheRequestThread() throws Exception {
        var threads = new java.util.concurrent.ConcurrentHashMap<String, Thread>();
        when(github.fetchRepository(anyString(), anyString())).thenAnswer(i -> {
            String name = i.getArgument(1);
            threads.put(name, Thread.currentThread());
            Mono<GithubResponse.Repository> found = Mono.just(repo(name));
            return "pin-one".equals(name) ? found.delayElement(java.time.Duration.ofMillis(50)) : found;
        });

        MvcResult started = mockMvc.perform(get("/api/layout/showcase?project=demo")).andReturn();
        started.getAsyncResult();

        assertEquals(Thread.currentThread(), threads.get("pin-one"));
        assertEquals(Thread.currentThread(), threads.get("pin-two"));
    }

    @Test
    void themeColoursTheShowcaseAndResponseIsCacheable() throws Exception {
        var response = dispatch("/api/layout/showcase?project=demo&theme=dracula")
                .andExpect(status().isOk()).andReturn().getResponse();

        assertTrue(response.getContentAsString().contains("282a36"), "dracula background");
        assertEquals("public, max-age=3600", response.getHeader("Cache-Control"));
    }

    @Test
    void placeholderResponseIsCachedOnlyBriefly() throws Exception {
        when(github.fetchRepository("acme", "pin-two")).thenReturn(Mono.empty());

        var response = dispatch("/api/layout/showcase?project=demo")
                .andExpect(status().isOk()).andReturn().getResponse();

        assertEquals("public, max-age=5", response.getHeader("Cache-Control"));
    }

    @Test
    void bannerFetchErrorIsCachedOnlyBriefly() throws Exception {
        when(github.fetchRepository("acme", "demo-app")).thenReturn(Mono.error(new IllegalStateException("down")));

        var response = dispatch("/api/layout/showcase?project=demo")
                .andExpect(status().isOk()).andReturn().getResponse();

        assertEquals("public, max-age=5", response.getHeader("Cache-Control"));
    }

    @Test
    void borderTrueFramesTheBannerAndEveryPin() throws Exception {
        String out = body("/api/layout/showcase?project=demo&border=true");

        assertEquals(1, out.split("class=\"frame\"", -1).length - 1, "banner frame");
        assertTrue(out.contains("stroke-opacity=\"1\""), "pin borders on");
    }

    @Test
    void bordersAreOffByDefaultOnTheBannerToo() throws Exception {
        String out = body("/api/layout/showcase?project=demo");

        assertEquals(0, out.split("class=\"frame\"", -1).length - 1);
    }

    @Test
    void unknownPresetAnswersNotFound() throws Exception {
        dispatch("/api/layout/showcase?project=nope").andExpect(status().isNotFound());
    }

    @Test
    void unsupportedLayoutAnswersBadRequest() throws Exception {
        dispatch("/api/layout/showcase?project=demo&layout=column").andExpect(status().isBadRequest());
    }
}
