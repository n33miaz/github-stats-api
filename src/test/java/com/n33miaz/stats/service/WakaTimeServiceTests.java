package com.n33miaz.stats.service;

import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WakaTimeServiceTests {

    private static final String FAKE_KEY = "waka_00000000-test-key";

    private final List<ClientRequest> requests = new ArrayList<>();

    private WakaTimeService newService() {
        ExchangeFunction stub = request -> {
            requests.add(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{}")
                    .build());
        };
        WakaTimeService service = new WakaTimeService(WebClient.builder().exchangeFunction(stub), java.time.Clock.systemDefaultZone());
        ReflectionTestUtils.setField(service, "apiKey", FAKE_KEY);
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        return service;
    }

    @Test
    void requestsCarryKeyInAuthorizationHeaderOnly() {
        WakaTimeService service = newService();

        service.getDailySummaries("someuser", 7).block();
        service.getAllTimeStats("someuser").block();
        service.getWeeklyStats("someuser").block();

        assertThat(requests).hasSize(3);
        String expected = "Basic " + Base64.getEncoder()
                .encodeToString(FAKE_KEY.getBytes(StandardCharsets.UTF_8));
        for (ClientRequest request : requests) {
            String url = request.url().toString();
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).as(url).isEqualTo(expected);
            assertThat(url).as(url).doesNotContain("api_key").doesNotContain(FAKE_KEY);
        }
    }
}
