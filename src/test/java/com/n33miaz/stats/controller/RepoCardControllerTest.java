package com.n33miaz.stats.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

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
import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.RepoCardService;

import reactor.core.publisher.Mono;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = RepoCardController.class, properties = { "spring.config.name=repo-card-test",
        "stats.allowed-users=demo-user" })
@Import({ HttpCacheConfig.class, RepoCardService.class, BorderPolicy.class, AllowedUsers.class })
class RepoCardControllerTest {

    private static final String BORDER_SHOWN = "stroke-opacity=\"1\"";
    private static final String NEUTRAL = ">Repository unavailable<";

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    GithubService githubService;

    @BeforeEach
    void stubRepository() {
        when(githubService.fetchReadableRepository("demo-user", "sample"))
                .thenReturn(Mono.just(new GithubResponse.Repository(
                "sample", "A sample repository", 1284, 97, new GithubResponse.PrimaryLanguage("Java", "#b07219"),
                null)));
    }

    private static MockHttpServletRequestBuilder repo() {
        return get("/api/repo").param("username", "demo-user").param("repo", "sample");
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
    void rendersTheCardWithTheDefaultMaxAge() throws Exception {
        MockHttpServletResponse response = perform(repo());

        assertThat(response.getHeader("Cache-Control")).isEqualTo("public, max-age=3600");
        assertThat(response.getContentAsString()).contains(">sample<", ">A sample repository<", ">Java<", ">1.3k<",
                ">97<", "fill=\"#0d1117\"", "animation:draw 3.00s").doesNotContain(BORDER_SHOWN);
    }

    @Test
    void lightThemeAndExplicitColoursApply() throws Exception {
        String svg = perform(repo().param("theme", "light").param("line_color", "#abc").param("title_color", "123456")
                .param("border_color", "fedcba").param("animation", "none")).getContentAsString();

        assertThat(svg).contains("fill=\"#fffefe\"", "#abc", "#123456", "stroke=\"#fedcba\"", BORDER_SHOWN)
                .doesNotContain("animation", "@keyframes");
    }

    @Test
    void badParametersGiveTheDefaultCard() throws Exception {
        String bad = "\"/><script>";
        String svg = perform(repo().param("theme", bad).param("animation", bad).param("duration", bad)
                .param("bg_color", bad).param("title_color", bad).param("text_color", bad).param("line_color", bad)
                .param("border_color", bad).param("border", bad).param("hide_border", bad)).getContentAsString();

        assertThat(svg).contains("@keyframes draw").isEqualTo(perform(repo()).getContentAsString());
    }

    @Test
    void durationIsClamped() throws Exception {
        for (String huge : List.of("1e999", "Infinity", "500")) {
            assertThat(perform(repo().param("duration", huge)).getContentAsString()).contains("animation:draw 20.00s");
        }
        assertThat(perform(repo().param("duration", "-3")).getContentAsString()).contains("animation:draw 0.50s");
        assertThat(perform(repo().param("duration", "NaN")).getContentAsString()).contains("animation:draw 3.00s");
    }

    @Test
    void borderCanBeTurnedOnAndOff() throws Exception {
        assertThat(perform(repo().param("border", "true")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(repo().param("hide_border", "false")).getContentAsString()).contains(BORDER_SHOWN);
        assertThat(perform(repo().param("border", "false").param("border_color", "ffffff")).getContentAsString())
                .doesNotContain(BORDER_SHOWN);
    }

    @Test
    void unavailableRepositoriesShareOneNeutralCard() throws Exception {
        when(githubService.fetchReadableRepository("demo-user", "hidden")).thenReturn(Mono.empty());
        when(githubService.fetchReadableRepository("demo-user", "failing"))
                .thenReturn(Mono.error(new IllegalStateException("secret detail")));

        MockHttpServletResponse hidden = perform(repo("hidden"));
        MockHttpServletResponse failing = perform(repo("failing"));

        assertThat(hidden.getContentAsString()).contains(NEUTRAL).doesNotContain("hidden", "private", "not found")
                .isEqualTo(failing.getContentAsString()).isEqualTo(perform(repo("a/b")).getContentAsString());
        assertThat(hidden.getHeader("Cache-Control")).isEqualTo("public, max-age=60")
                .isEqualTo(failing.getHeader("Cache-Control"));
    }

    @Test
    void impossibleNamesNeverReachGithub() throws Exception {
        for (String name : List.of("a/b", "..", ".", "x".repeat(101), "\"/><script>", "a b")) {
            assertThat(perform(repo(name)).getContentAsString()).as(name).contains(NEUTRAL)
                    .doesNotContain("<script");
        }
        verify(githubService, never()).fetchReadableRepository(anyString(), anyString());
    }

    @Test
    void missingParametersGiveANotice() throws Exception {
        assertThat(perform(get("/api/repo")).getContentAsString()).contains("Missing parameter: username");
        assertThat(perform(get("/api/repo").param("username", "demo-user").param("repo", " ")).getContentAsString())
                .contains("Missing parameter: repo");
        verify(githubService, never()).fetchReadableRepository(anyString(), anyString());
    }

    @Test
    void unlistedUsersAreRefused() throws Exception {
        assertThat(perform(get("/api/repo").param("username", "someone-else").param("repo", "sample"))
                .getContentAsString()).contains("Access Restricted");
        verify(githubService, never()).fetchReadableRepository(anyString(), anyString());
    }

    private static MockHttpServletRequestBuilder repo(String name) {
        return get("/api/repo").param("username", "demo-user").param("repo", name);
    }
}
