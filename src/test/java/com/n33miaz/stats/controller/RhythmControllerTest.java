package com.n33miaz.stats.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.n33miaz.stats.config.HttpCacheConfig;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.RhythmService;
import com.n33miaz.stats.service.SvgService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = RhythmController.class, properties = { "spring.config.name=rhythm-test",
        "stats.allowed-users=demo-user" })
@Import({ HttpCacheConfig.class, RhythmService.class, SvgService.class, BorderPolicy.class, AllowedUsers.class })
class RhythmControllerTest {

    private static final String BORDER_SHOWN = "stroke-opacity=\"1\"";

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    GithubService githubService;
    @MockitoBean
    Clock clock;

    @BeforeEach
    void stubServices() {
        when(clock.getZone()).thenReturn(ZoneId.of("America/Sao_Paulo"));
        when(clock.instant()).thenReturn(Instant.parse("2026-11-28T12:00:00Z"));
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.just(calendar("2026-11-28", 3)));
    }

    private static GithubContributionResponse calendar(String date, int count) {
        var day = new GithubContributionResponse.ContributionDay(date, count, "#ebedf0");
        return new GithubContributionResponse(new GithubContributionResponse.Data(new GithubContributionResponse.User(
                new GithubContributionResponse.ContributionsCollection(new GithubContributionResponse.ContributionCalendar(
                        List.of(new GithubContributionResponse.Week(List.of(day))))))));
    }

    private static MockHttpServletRequestBuilder rhythm() {
        return get("/api/rhythm").param("username", "demo-user");
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentType()).startsWith("image/svg+xml");
        return result.getResponse();
    }

    @Test
    void rendersTheRadialCardWithTheStatsMaxAge() throws Exception {
        MockHttpServletResponse response = perform(rhythm());

        assertThat(response.getHeader("Cache-Control")).isEqualTo("public, max-age=3600");
        assertThat(response.getContentAsString())
                .contains(">Weekday rhythm<", ">Saturday<", ">100%<", "fill=\"#0d1117\"", "<circle", "@keyframes draw")
                .isEqualTo(perform(rhythm().param("layout", "Radial")).getContentAsString())
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void layoutAndWeekStartApply() throws Exception {
        String svg = perform(rhythm().param("layout", " BARS ").param("week_start", "Sunday")).getContentAsString();

        assertThat(svg).doesNotContain("<circle").containsSubsequence(">Sun<", ">Mon<", ">Sat<");
        assertThat(perform(rhythm()).getContentAsString()).containsSubsequence(">Mon<", ">Sat<", ">Sun<");
    }

    @Test
    void lightThemeAndExplicitColoursApply() throws Exception {
        String svg = perform(rhythm().param("theme", "light").param("bar_color", "#abc").param("best_color", "123456")
                .param("border_color", "fedcba").param("animation", "none").param("custom_title", "<b>&"))
                .getContentAsString();

        assertThat(svg).contains("fill=\"#fffefe\"", "fill=\"#abc\"", "fill=\"#123456\"", "stroke=\"#fedcba\"",
                BORDER_SHOWN, ">&lt;b&gt;&amp;<").doesNotContain("animation", "@keyframes");
    }

    @Test
    void badParametersGiveTheDefaultCard() throws Exception {
        String bad = "\"/><script>";
        MockHttpServletRequestBuilder request = rhythm();
        for (String name : List.of("layout", "week_start", "theme", "animation", "duration", "bg_color", "title_color",
                "text_color", "bar_color", "best_color", "border_color", "border", "hide_border")) {
            request.param(name, bad);
        }

        assertThat(perform(request).getContentAsString()).contains("@keyframes draw")
                .isEqualTo(perform(rhythm()).getContentAsString());
    }

    @Test
    void durationIsClamped() throws Exception {
        for (String huge : List.of("1e999", "Infinity", "500")) {
            assertThat(perform(rhythm().param("duration", huge)).getContentAsString()).contains("animation:draw 8.00s");
        }
        assertThat(perform(rhythm().param("duration", "-3")).getContentAsString()).contains("animation:draw 0.20s");
        assertThat(perform(rhythm().param("duration", "NaN")).getContentAsString()).contains("animation:draw 0.80s");
    }

    @Test
    void borderCanBeTurnedOnAndOff() throws Exception {
        assertThat(perform(rhythm().param("border", "true")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(rhythm().param("hide_border", "false")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(rhythm().param("border_color", "#fedcba")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(rhythm().param("border", "false").param("border_color", "ffffff")).getContentAsString())
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void theUtcDayAheadOfTheLocalDateIsCounted() throws Exception {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-01T01:00:00Z"));
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.just(calendar("2026-12-01", 7)));

        assertThat(perform(rhythm()).getContentAsString()).contains(">Tuesday<", ">Dec 1, 2026<", ">100%<");
    }

    @Test
    void missingUsernameGivesANotice() throws Exception {
        assertThat(perform(get("/api/rhythm")).getContentAsString()).contains("Missing parameter: username");
        verify(githubService, never()).fetchContributions(anyString());
    }

    @Test
    void unlistedUsersAreRefused() throws Exception {
        assertThat(perform(get("/api/rhythm").param("username", "someone-else")).getContentAsString())
                .contains("Access Restricted");
        verify(githubService, never()).fetchContributions(anyString());
    }

    @Test
    void missingDataShowsTheLoadingCardBriefly() throws Exception {
        for (Mono<GithubContributionResponse> failure : List.of(Mono.<GithubContributionResponse>empty(),
                Mono.<GithubContributionResponse>error(new IllegalStateException("down")))) {
            when(githubService.fetchContributions(anyString())).thenReturn(failure);
            MockHttpServletResponse response = perform(rhythm());

            assertThat(response.getContentAsString()).contains("Loading Weekday Rhythm...", "prefers-reduced-motion");
            assertThat(response.getHeader("Cache-Control")).isEqualTo("public, max-age=5");
            assertThat(perform(rhythm().param("animation", "none")).getContentAsString())
                    .contains("Loading Weekday Rhythm...").doesNotContain("animation", "@keyframes");
        }
    }
}
