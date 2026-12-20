package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Mono;

/** The services share one WebClient.Builder bean; none may leave its settings on it. */
class SharedWebClientBuilderTest {

    @Test
    void githubCredentialsStayOffClientsBuiltLater() {
        List<ClientRequest> sent = new CopyOnWriteArrayList<>();
        WebClient.Builder shared = WebClient.builder().exchangeFunction(request -> {
            sent.add(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK).build());
        });

        new GithubService(shared, "test-token", Clock.systemUTC());
        new WakaTimeService(shared, Clock.systemUTC());
        new LastFmService(shared);
        shared.build().get().uri("http://images.example.test/cover.jpg").retrieve().toBodilessEntity().block();

        assertThat(sent).hasSize(1);
        HttpHeaders headers = sent.get(0).headers();
        assertThat(headers.containsKey(HttpHeaders.AUTHORIZATION)).isFalse();
        assertThat(headers.containsKey(HttpHeaders.ACCEPT)).isFalse();
    }
}
