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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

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

@WebMvcTest(controllers = StatsController.class, properties = "spring.config.name=showcase-test")
@org.springframework.context.annotation.Import({ com.n33miaz.stats.config.HttpCacheConfig.class,
        com.n33miaz.stats.config.ClockConfig.class,
        com.n33miaz.stats.limit.AllowedUsers.class })
class StatsControllerBannerIconTest {

    private static final String DATA_URI = "data:image/svg+xml;base64,PHN2Zy8+";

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
        when(github.fetchRepository(anyString(), anyString())).thenAnswer(i -> Mono.just(
                new GithubResponse.Repository(i.getArgument(1), "Demo", 3, 1,
                        new GithubResponse.PrimaryLanguage("Java", "#b07219"), null)));
        when(badges.getIconBase64("java")).thenReturn(Mono.just(DATA_URI));
        when(badges.getIconBase64("nonexistent")).thenReturn(Mono.just(fallback()));
        when(catalog.find("plain")).thenReturn(Optional.of(
                new Showcase("plain", new RepoRef("acme", "demo-app"), List.of())));
        when(catalog.find("iconic")).thenReturn(Optional.of(
                new Showcase("iconic", new RepoRef("acme", "demo-app"), List.of(), "java")));
        when(catalog.find("bookish")).thenReturn(Optional.of(
                new Showcase("bookish", new RepoRef("acme", "demo-app"), List.of(), "book")));
        when(catalog.find("generic")).thenReturn(Optional.of(new Showcase("generic", null, List.of())));
    }

    private static String fallback() {
        // the same placeholder the badge pipeline returns for an unknown icon
        return new BadgeService(org.springframework.web.reactive.function.client.WebClient.builder())
                .getIconBase64("Bad Name!").block();
    }

    private String body(String url) throws Exception {
        MvcResult started = mockMvc.perform(get(url)).andExpect(request().asyncStarted()).andReturn();
        return mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
    }

    @Test
    void bannerIsNeutralByDefault() throws Exception {
        String out = body("/api/banner");
        assertTrue(out.contains("banner-monogram") && out.contains(">PT</text>"), out);
        assertTrue(out.contains("fill: #2f81f7;") && !out.contains("762075"), out);
        assertTrue(!out.contains("scale(0.5)") && !out.contains("<a href"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "title=LumiLivre", "title=lumilivre-web", "title=Library&repo=lumilivre-api",
            "title=Library&repo=acme/LumiLivre-app", "title=LumiLivre&icon=book", "title=LumiLivre&theme=lumilivre" })
    void lumilivreRepositoriesKeepTheirTheme(String query) throws Exception {
        String out = body("/api/banner?" + query);
        assertTrue(out.contains("scale(0.5)") && out.contains("fill: #762075;"), out);
    }

    @ParameterizedTest
    @ValueSource(strings = { "title=Demo&icon=book", "title=Demo&icon=BOOK", "title=Demo&theme=lumilivre",
            "title=My-lumilivre", "title=LumiLivre&repo=demo-app", "title=Demo&repo=lumilivre/demo-app" })
    void otherRepositoriesNeverGetTheBook(String query) throws Exception {
        String out = body("/api/banner?" + query);
        assertTrue(out.contains("banner-monogram") && !out.contains("scale(0.5)"), out);
    }

    @Test
    void lumilivreThemeAcceptsOtherSymbolsAndColours() throws Exception {
        String out = body("/api/banner?title=LumiLivre&icon=monogram");
        assertTrue(out.contains("banner-monogram") && out.contains("fill: #762075;"), out);
        assertTrue(body("/api/banner?title=LumiLivre&title_color=abcdef").contains("fill: #abcdef;"));
    }

    @Test
    void bannerIconNoneHasNoIconGroup() throws Exception {
        String out = body("/api/banner?icon=none");
        assertTrue(!out.contains("scale(0.5)") && !out.contains("<image") && !out.contains("banner-monogram"));
    }

    @Test
    void bannerIconMonogramRendersInitials() throws Exception {
        String o = body("/api/banner?icon=monogram&title=Foo-Bar");
        assertTrue(o.contains(">FB</text>"), o);
    }

    @Test
    void bannerBadgeIconIsResolvedThroughTheBadgePipeline() throws Exception {
        assertTrue(body("/api/banner?icon=java").contains("href=\"" + DATA_URI + "\""));
    }

    @Test
    void bannerUnknownIconFallsBackToNone() throws Exception {
        assertEquals(body("/api/banner?icon=none"), body("/api/banner?icon=nonexistent"));
    }

    @Test
    void showcaseRepositoryBannerDefaultsToMonogram() throws Exception {
        String out = body("/api/layout/showcase?project=plain");
        assertTrue(out.contains("banner-monogram") && out.contains(">DA</text>"), out);
        assertTrue(!out.contains("scale(0.5)"));
    }

    @Test
    void showcasePresetIconIsUsed() throws Exception {
        assertTrue(body("/api/layout/showcase?project=iconic").contains("href=\"" + DATA_URI + "\""));
        assertTrue(body("/api/layout/showcase?project=bookish").contains("banner-monogram"));
    }

    @Test
    void showcaseGenericBannerIsNeutral() throws Exception {
        assertTrue(body("/api/layout/showcase?project=generic").contains("banner-monogram"));
    }

    @Test
    void showcaseLumilivreRepositoryUsesTheBookEvenWhenDegraded() throws Exception {
        when(catalog.find("library")).thenReturn(Optional.of(
                new Showcase("library", new RepoRef("acme", "lumilivre-web"), List.of())));
        assertTrue(body("/api/layout/showcase?project=library").contains("scale(0.5)"));
        when(github.fetchRepository("acme", "lumilivre-web")).thenReturn(Mono.empty());
        assertTrue(body("/api/layout/showcase?project=library").contains("scale(0.5)"));
    }

    @Test
    void showcaseDegradedBannerStillUsesTheMonogram() throws Exception {
        when(github.fetchRepository("acme", "demo-app")).thenReturn(Mono.empty());
        assertTrue(body("/api/layout/showcase?project=plain").contains("banner-monogram"));
    }

    private String cacheControl(String url) throws Exception {
        MvcResult started = mockMvc.perform(get(url)).andExpect(request().asyncStarted()).andReturn();
        return mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse()
                .getHeader("Cache-Control");
    }

    @Test
    void showcaseIconLookupFailureUsesTheShortCache() throws Exception {
        when(badges.getIconBase64("java")).thenReturn(Mono.error(new RuntimeException("upstream down")));
        assertEquals("public, max-age=5", cacheControl("/api/layout/showcase?project=iconic"));
    }

    @Test
    void showcaseIconLookupEmptyUsesTheShortCache() throws Exception {
        when(badges.getIconBase64("java")).thenReturn(Mono.empty());
        assertEquals("public, max-age=5", cacheControl("/api/layout/showcase?project=iconic"));
    }

    @Test
    void showcaseResolvedIconKeepsTheLongCache() throws Exception {
        assertEquals("public, max-age=3600", cacheControl("/api/layout/showcase?project=iconic"));
    }
}
