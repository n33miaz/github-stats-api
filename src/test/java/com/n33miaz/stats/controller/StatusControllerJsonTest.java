package com.n33miaz.stats.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.service.SourceHealthTracker;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.LastFmService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The JSON as the application serialises it, with every source ok. */
@WebMvcTest(StatusController.class)
@Import({ StatusControllerJsonTest.TrackerConfig.class, com.n33miaz.stats.limit.AllowedUsers.class })
class StatusControllerJsonTest {

    private static final String OWNER = "fixture-owner";

    @TestConfiguration
    static class TrackerConfig {
        @Bean
        SourceHealthTracker sourceHealthTracker() {
            return new SourceHealthTracker(
                    Clock.fixed(Instant.parse("2026-03-10T12:00:00Z"), ZoneOffset.UTC),
                    StatusProperties.defaults(),
                new AllowedUsers(OWNER, "", 10));
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SourceHealthTracker tracker;

    private <T> T wired(T service) {
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        ReflectionTestUtils.setField(service, "sourceHealth", tracker);
        return service;
    }

    private static WebClient.Builder answering(String body) {
        return WebClient.builder().exchangeFunction(request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build()));
    }

    private void succeedEverySource() {
        WakaTimeService wakaTime = wired(new WakaTimeService(answering("{\"data\":{\"languages\":[]}}"), Clock.systemUTC()));
        ReflectionTestUtils.setField(wakaTime, "apiKey", "test-key");
        wakaTime.getWeeklyStats(OWNER).block();

        GithubService github = wired(new GithubService(answering("{\"data\":{\"user\":{\"contributionsCollection\":{\"contributionCalendar\":{\"weeks\":[]}}}}}"), "test-token", Clock.systemUTC()));
        ReflectionTestUtils.setField(github, "webClient", answering("{\"data\":{\"user\":{\"contributionsCollection\":{\"contributionCalendar\":{\"weeks\":[]}}}}}").build());
        github.fetchContributions(OWNER).block();

        LastFmService lastFm = wired(new LastFmService(answering("{}")));
        ReflectionTestUtils.setField(lastFm, "apiKey", "test-key");
        ReflectionTestUtils.invokeMethod(lastFm, "storeRecent", OWNER,
                new LastFmService.TrackInfo("Song", "Artist", "", "", false, "", 0));
    }

    private static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void okReportHasExactlyTheDocumentedFields() throws Exception {
        succeedEverySource();

        JsonNode body = new ObjectMapper().readTree(
                mvc.perform(get("/api/status")).andReturn().getResponse().getContentAsString());

        assertThat(fields(body)).containsExactlyInAnyOrder("status", "sources");
        assertThat(body.get("status").asText()).isEqualTo("ok");
        assertThat(fields(body.get("sources"))).containsExactlyInAnyOrder("github", "wakatime", "lastfm");
        for (JsonNode source : body.get("sources")) {
            assertThat(fields(source)).containsExactlyInAnyOrder("status", "dataAgeSeconds", "lastFailureAt", "lastError");
            assertThat(source.get("status").asText()).isEqualTo("ok");
            assertThat(source.get("dataAgeSeconds").asLong(-1)).isZero();
            assertThat(source.get("lastFailureAt").isNull()).isTrue();
            assertThat(source.get("lastError").isNull()).isTrue();
        }
    }
}
