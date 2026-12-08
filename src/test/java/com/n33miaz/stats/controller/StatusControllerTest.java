package com.n33miaz.stats.controller;

import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.filter.UserRestrictionFilter;
import com.n33miaz.stats.service.SourceHealthTracker;
import com.n33miaz.stats.service.WakaTimeService;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StatusControllerTest {

    private static final String OWNER = "fixture-owner";
    private static final String KEY = "waka_00000000-test-key";

    private final SourceHealthTracker tracker = new SourceHealthTracker(
            Clock.fixed(Instant.parse("2026-03-10T12:00:00Z"), ZoneOffset.UTC), StatusProperties.defaults(),
                new AllowedUsers(OWNER, "", 10));

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new StatusController(tracker))
            .addFilters(new UserRestrictionFilter(new AllowedUsers(OWNER, "", 10)))
            .build();

    @Test
    void reportsEverySourceWithoutCaching() throws Exception {
        mvc.perform(get("/api/status"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("stale"))
                .andExpect(jsonPath("$.sources.github.status").value("stale"))
                .andExpect(jsonPath("$.sources.github.dataAgeSeconds").isEmpty())
                .andExpect(jsonPath("$.sources.wakatime.status").value("stale"))
                .andExpect(jsonPath("$.sources.lastfm.status").value("stale"));
    }

    @Test
    void failureBodyHasNoSecretsAndNoUpstreamCallIsMade() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            calls.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.UNAUTHORIZED).body(KEY).build());
        });
        WakaTimeService service = new WakaTimeService(builder, Clock.systemUTC());
        ReflectionTestUtils.setField(service, "apiKey", KEY);
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        ReflectionTestUtils.setField(service, "sourceHealth", tracker);
        service.getWeeklyStats(OWNER).block();

        String body = mvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.status").value("failing"))
                .andExpect(jsonPath("$.sources.wakatime.status").value("failing"))
                .andExpect(jsonPath("$.sources.wakatime.lastFailureAt").value("2026-03-10T12:00:00Z"))
                .andReturn().getResponse().getContentAsString();

        assertThat(calls).hasValue(1);
        assertThat(body).doesNotContain(KEY, OWNER, "://", "Exception", "Unauthorized", "Basic ", "api_key");
    }
}
