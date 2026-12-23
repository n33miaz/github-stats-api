package com.n33miaz.stats.service;

import com.n33miaz.stats.config.WakaTimeOAuthProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class WakaTimeTokenRotationTest {

    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> responseJson = new AtomicReference<>();
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
    private final WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties() {
        @Override
        public boolean isConfigured() {
            return true;
        }
    };
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            try (exchange) {
                requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = responseJson.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void rotatedRefreshTokenSurvivesAnOutOfRangeExpiry() {
        WakaTimeTokenProvider provider = provider();
        responseJson.set("{\"access_token\":\"a1\",\"refresh_token\":\"rotated\",\"expires_in\":9223372036854775807}");
        assertThat(provider.accessToken().block(Duration.ofSeconds(10))).isEqualTo("a1");
        assertThat(requestBodies).hasSize(1);

        now.set(now.get().plus(Duration.ofMinutes(30)));
        assertThat(provider.accessToken().block(Duration.ofSeconds(10))).isEqualTo("a1");
        assertThat(requestBodies).hasSize(1);

        now.set(now.get().plus(Duration.ofHours(1)));
        responseJson.set("{\"access_token\":\"a2\",\"refresh_token\":\"rotated-2\",\"expires_in\":3600}");
        provider.accessToken().block(Duration.ofSeconds(10));

        assertThat(requestBodies).hasSize(2);
        assertThat(requestBodies.get(1)).contains("refresh_token=rotated");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"expires_in\":\"soon\"",
            "\"expires_in\":99999999999999999999",
            "\"expires_in\":{}",
            "\"expires_at\":{}"})
    void rotatedRefreshTokenSurvivesAnUnreadableLifetime(String lifetime) {
        WakaTimeTokenProvider provider = provider();
        respondWith("\"access_token\":\"a1\",\"refresh_token\":\"rotated\"," + lifetime);
        assertThat(token(provider)).isEqualTo("a1");

        advance(properties.getDefaultTokenTtl());
        assertNextExchangeSendsTheRotatedToken(provider);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"access_token\":\"\",", "\"access_token\":{},"})
    void rotatedRefreshTokenSurvivesAnInvalidAccessToken(String accessToken) {
        WakaTimeTokenProvider provider = provider();
        respondWith(accessToken + "\"refresh_token\":\"rotated\",\"expires_in\":3600");
        assertThat(token(provider)).isNull();

        advance(properties.getRetryAfterFailure());
        assertNextExchangeSendsTheRotatedToken(provider);
    }

    @Test
    void refreshTokenIsStoredBeforeTheExpiryIsComputed() {
        properties.setDefaultTokenTtl(Duration.ofSeconds(Long.MAX_VALUE));
        WakaTimeTokenProvider provider = provider();
        respondWith("\"access_token\":\"a1\",\"refresh_token\":\"rotated\"");
        assertThat(token(provider)).isNull();

        advance(properties.getRetryAfterFailure());
        assertNextExchangeSendsTheRotatedToken(provider);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"expires_in\":31000000000000000", "\"expires_at\":\"9999-12-31T23:59:59Z\""})
    void reportedLifetimeIsCapped(String lifetime) {
        WakaTimeTokenProvider provider = provider();
        respondWith("\"access_token\":\"a1\",\"refresh_token\":\"rotated\"," + lifetime);
        assertThat(token(provider)).isEqualTo("a1");

        advance(Duration.ofDays(364));
        assertThat(token(provider)).isEqualTo("a1");
        assertThat(requestBodies).hasSize(1);

        advance(Duration.ofDays(1));
        assertNextExchangeSendsTheRotatedToken(provider);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7200", "\"7200\"", "7200.5"})
    void readableLifetimeIsHonored(String expiresIn) {
        WakaTimeTokenProvider provider = provider();
        respondWith("\"access_token\":\"a1\",\"refresh_token\":\"rotated\",\"expires_in\":" + expiresIn);
        assertThat(token(provider)).isEqualTo("a1");

        advance(Duration.ofMinutes(118));
        assertThat(token(provider)).isEqualTo("a1");
        assertThat(requestBodies).hasSize(1);

        advance(Duration.ofMinutes(2));
        assertNextExchangeSendsTheRotatedToken(provider);
    }

    /** The second call runs inside the completion signal of the first, so no scheduling is involved. */
    @ParameterizedTest
    @ValueSource(strings = {"", "\"access_token\":\"a1\","})
    void callMadeOnCompletionStartsANewExchange(String accessToken) {
        List<Sinks.One<ClientResponse>> exchanges = new CopyOnWriteArrayList<>();
        WakaTimeTokenProvider provider = provider(WebClient.builder().exchangeFunction(request -> {
            Sinks.One<ClientResponse> response = Sinks.one();
            exchanges.add(response);
            return response.asMono();
        }));
        AtomicReference<String> renewed = new AtomicReference<>();
        provider.accessToken().subscribe(token -> { }, error -> { }, () -> {
            advance(Duration.ofHours(2));
            provider.accessToken().subscribe(renewed::set);
        });
        assertThat(exchanges).hasSize(1);

        exchanges.get(0).tryEmitValue(tokenResponse(
                accessToken + "\"refresh_token\":\"rotated\",\"expires_in\":3600"));
        assertThat(exchanges).hasSize(2);

        exchanges.get(1).tryEmitValue(tokenResponse(
                "\"access_token\":\"a2\",\"refresh_token\":\"rotated-2\",\"expires_in\":3600"));
        assertThat(renewed.get()).isEqualTo("a2");
    }

    private static ClientResponse tokenResponse(String jsonFields) {
        return ClientResponse.create(HttpStatus.OK)
                .header("Content-Type", "application/json")
                .body("{" + jsonFields + "}")
                .build();
    }

    private void assertNextExchangeSendsTheRotatedToken(WakaTimeTokenProvider provider) {
        respondWith("\"access_token\":\"a2\",\"refresh_token\":\"rotated-2\",\"expires_in\":3600");
        assertThat(token(provider)).isEqualTo("a2");
        assertThat(requestBodies).hasSize(2);
        assertThat(requestBodies.get(1)).endsWith("&refresh_token=rotated");
    }

    private void respondWith(String jsonFields) {
        responseJson.set("{" + jsonFields + "}");
    }

    private void advance(Duration duration) {
        now.set(now.get().plus(duration));
    }

    private static String token(WakaTimeTokenProvider provider) {
        return provider.accessToken().block(Duration.ofSeconds(10));
    }

    private WakaTimeTokenProvider provider() {
        return provider(WebClient.builder());
    }

    private WakaTimeTokenProvider provider(WebClient.Builder webClientBuilder) {
        properties.setClientId("fake-client");
        properties.setClientSecret("fake-secret");
        properties.setRefreshToken("initial");
        properties.setTokenUrl("http://" + server.getAddress().getHostString() + ":"
                + server.getAddress().getPort() + "/token");
        Clock clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        return new WakaTimeTokenProvider(properties, webClientBuilder, clock);
    }
}
