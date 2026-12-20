package com.n33miaz.stats.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.n33miaz.stats.config.ClockConfig;
import com.n33miaz.stats.config.HttpCacheConfig;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;

import reactor.core.publisher.Mono;

/**
 * Every query form that MVC binds to a user parameter must go through the user restriction
 * filter: Spring falls back to {@code name[]} when {@code name} is absent.
 */
@WebMvcTest(controllers = ContribController.class, properties = { "spring.config.name=binding-test",
        "stats.allowed-users=demo-user" })
@Import({ HttpCacheConfig.class, ClockConfig.class, ContribService.class, AllowedUsers.class })
class UserParameterBindingTest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    GithubService githubService;
    @MockitoBean
    WakaTimeService wakaTimeService;
    @MockitoBean
    SvgService svgService;

    @ParameterizedTest
    @ValueSource(strings = { "username[]=guest-demo", "username=demo-user&waka_user[]=guest-demo",
            "username=demo-user&waka_user[]=current", "username[]=demo-user&waka_user[]=guest-demo" })
    void unlistedUserInABracketedParameterNeverReachesAProvider(String query) throws Exception {
        when(githubService.fetchContributions(anyString())).thenReturn(Mono.empty());
        when(wakaTimeService.getDailySummaries(anyString(), anyInt())).thenReturn(Mono.empty());

        MockHttpServletRequestBuilder request = get("/api/contrib").param("metric", "both");
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            request.param(parts[0], parts[1]);
        }
        String body = perform(request).getResponse().getContentAsString();

        assertThat(body).contains("Access Restricted");
        verify(githubService, never()).fetchContributions(anyString());
        verify(wakaTimeService, never()).getDailySummaries(anyString(), anyInt());
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            return mockMvc.perform(asyncDispatch(result)).andReturn();
        }
        return result;
    }
}
