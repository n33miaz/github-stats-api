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
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.YearService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = YearController.class, properties = { "spring.config.name=year-test",
        "stats.allowed-users=demo-user" })
@Import({ HttpCacheConfig.class, YearService.class, SvgService.class, BorderPolicy.class, AllowedUsers.class })
class YearControllerTest {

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

    private static MockHttpServletRequestBuilder year() {
        return get("/api/year").param("username", "demo-user");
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
    void rendersTheCardWithTheStatsMaxAge() throws Exception {
        MockHttpServletResponse response = perform(year());

        assertThat(response.getHeader("Cache-Control")).isEqualTo("public, max-age=3600");
        assertThat(response.getContentAsString())
                .contains(">Year in review<", ">3 contributions<", ">Nov 2026<", "fill=\"#0d1117\"", "@keyframes grow")
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void lightThemeAndExplicitColoursApply() throws Exception {
        String svg = perform(year().param("theme", "light").param("bar_color", "#abc").param("best_color", "123456")
                .param("border_color", "fedcba").param("animation", "none").param("custom_title", "<b>&"))
                .getContentAsString();

        assertThat(svg).contains("fill=\"#fffefe\"", "fill=\"#abc\"", "fill=\"#123456\"", "stroke=\"#fedcba\"",
                BORDER_SHOWN, ">&lt;b&gt;&amp;<").doesNotContain("animation", "@keyframes");
    }

    @Test
    void badParametersGiveTheDefaultCard() throws Exception {
        String bad = "\"/><script>";
        String svg = perform(year().param("theme", bad).param("animation", bad).param("duration", bad)
                .param("bg_color", bad).param("title_color", bad).param("text_color", bad).param("bar_color", bad)
                .param("best_color", bad).param("border", bad).param("hide_border", bad)).getContentAsString();

        assertThat(svg).contains("@keyframes grow").isEqualTo(perform(year()).getContentAsString());
    }

    @Test
    void durationIsClamped() throws Exception {
        for (String huge : List.of("1e999", "Infinity", "500")) {
            assertThat(perform(year().param("duration", huge)).getContentAsString()).contains("animation:grow 5.00s");
        }
        assertThat(perform(year().param("duration", "-3")).getContentAsString()).contains("animation:grow 0.13s");
        assertThat(perform(year().param("duration", "NaN")).getContentAsString()).contains("animation:grow 0.50s");
    }

    @Test
    void borderCanBeTurnedOnAndOff() throws Exception {
        assertThat(perform(year().param("border", "true")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(year().param("hide_border", "false")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(year().param("border", "false").param("border_color", "ffffff")).getContentAsString())
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void onlyAValidBorderColourTurnsTheBorderOn() throws Exception {
        for (String invalid : List.of("invalid", "#12", " ", "\"/><script>")) {
            assertThat(perform(year().param("border_color", invalid)).getContentAsString()).as(invalid)
                    .isEqualTo(perform(year()).getContentAsString()).doesNotContain(BORDER_SHOWN);
        }
        assertThat(perform(year().param("border_color", "#fedcba")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(year().param("border_color", "invalid").param("border", "true")).getContentAsString())
                .contains(BORDER_SHOWN);
        assertThat(perform(year().param("border_color", "invalid").param("hide_border", "false")).getContentAsString())
                .contains(BORDER_SHOWN);
        assertThat(perform(year().param("border_color", "fedcba").param("hide_border", "true")).getContentAsString())
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void theUtcDayAheadOfTheLocalDateIsCounted() throws Exception {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-01T01:00:00Z"));
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.just(calendar("2026-12-01", 7)));

        assertThat(perform(year()).getContentAsString()).contains(">7 contributions<", ">Jan 2026 - Dec 2026<");
    }

    @Test
    void missingUsernameGivesANotice() throws Exception {
        assertThat(perform(get("/api/year")).getContentAsString()).contains("Missing parameter: username");
        verify(githubService, never()).fetchContributions(anyString());
    }

    @Test
    void unlistedUsersAreRefused() throws Exception {
        assertThat(perform(get("/api/year").param("username", "someone-else")).getContentAsString())
                .contains("Access Restricted");
        verify(githubService, never()).fetchContributions(anyString());
    }

    @Test
    void missingDataShowsTheLoadingCardBriefly() throws Exception {
        for (Mono<GithubContributionResponse> failure : List.of(Mono.<GithubContributionResponse>empty(),
                Mono.<GithubContributionResponse>error(new IllegalStateException("down")))) {
            when(githubService.fetchContributions(anyString())).thenReturn(failure);
            MockHttpServletResponse response = perform(year());

            assertThat(response.getContentAsString()).contains("Loading Year in Review...");
            assertThat(response.getHeader("Cache-Control")).isEqualTo("public, max-age=5");
        }
    }

    @Test
    void loadingCardHonoursTheMotionOptions() throws Exception {
        for (Mono<GithubContributionResponse> failure : List.of(Mono.<GithubContributionResponse>empty(),
                Mono.<GithubContributionResponse>error(new IllegalStateException("down")))) {
            when(githubService.fetchContributions(anyString())).thenReturn(failure);

            MockHttpServletResponse still = perform(year().param("animation", "none"));
            assertThat(still.getContentAsString()).contains("Loading Year in Review...")
                    .doesNotContain("animation", "@keyframes");
            assertThat(still.getHeader("Cache-Control")).isEqualTo("public, max-age=5");

            assertThat(perform(year()).getContentAsString()).contains("animation: pulse",
                    "@media (prefers-reduced-motion: reduce) { .pulse { animation: none; } }");
        }
    }
}
