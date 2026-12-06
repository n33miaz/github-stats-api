package com.n33miaz.stats.service;

import com.n33miaz.stats.config.GithubConfig;
import com.n33miaz.stats.config.WakaTimeOAuthProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs against the production WebClient configuration, whose 10 s response
 * timeout is fixed, so the local server has to stay silent for longer than that.
 */
class WakaTimeTokenExchangeDeadlineTest {

    private static final Duration SERVER_DELAY = Duration.ofSeconds(11);
    private static final Duration EXCHANGE_TIMEOUT = Duration.ofSeconds(14);
    private static final Duration BLOCK_TIMEOUT = Duration.ofSeconds(20);
    private static final String TOKEN_JSON =
            "{\"access_token\":\"fake-access\",\"refresh_token\":\"fake-rotated\",\"expires_in\":3600}";

    private final AtomicInteger tokenRequests = new AtomicInteger();
    private ExecutorService executor;
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        executor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/token/slow", exchange -> {
            tokenRequests.incrementAndGet();
            respondAfter(exchange, SERVER_DELAY);
        });
        server.createContext("/token/fast", exchange -> respondAfter(exchange, Duration.ZERO));
        server.createContext("/other/slow", exchange -> respondAfter(exchange, SERVER_DELAY));
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    void tokenExchangeMayOutlastTheClientResponseTimeout() {
        WakaTimeTokenProvider provider = provider(new GithubConfig().webClientBuilder(), "/token/slow");

        String token = provider.accessToken().block(BLOCK_TIMEOUT);

        assertThat(tokenRequests).hasValue(1);
        assertThat(token).isEqualTo("fake-access");
    }

    @Test
    void otherRequestsKeepTheClientResponseTimeout() {
        WebClient.Builder builder = new GithubConfig().webClientBuilder();
        assertThat(provider(builder, "/token/fast").accessToken().block(BLOCK_TIMEOUT)).isEqualTo("fake-access");

        assertThatThrownBy(() -> builder.build().get()
                .uri(url("/other/slow"))
                .retrieve()
                .bodyToMono(String.class)
                .block(BLOCK_TIMEOUT))
                .hasRootCauseInstanceOf(io.netty.handler.timeout.ReadTimeoutException.class);
    }

    private WakaTimeTokenProvider provider(WebClient.Builder builder, String tokenPath) {
        // The real guard only accepts https; the local server speaks plain http.
        WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties() {
            @Override
            public boolean isConfigured() {
                return true;
            }
        };
        properties.setClientId("fake-client");
        properties.setClientSecret("fake-secret");
        properties.setRefreshToken("fake-refresh");
        properties.setTokenUrl(url(tokenPath));
        properties.setExchangeTimeout(EXCHANGE_TIMEOUT);
        return new WakaTimeTokenProvider(properties, builder, Clock.systemUTC());
    }

    private String url(String path) {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + path;
    }

    private static void respondAfter(HttpExchange exchange, Duration delay) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            Thread.sleep(delay.toMillis());
            byte[] body = TOKEN_JSON.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
