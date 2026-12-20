package com.n33miaz.stats.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/**
 * WakaTime summaries for a busy week (many projects, dependencies and machines per day) go well
 * past the 256 KB WebClient default; the shared REST client must still decode them.
 */
class RestClientBufferLimitTest {

    private HttpServer server;
    private String body;

    @BeforeEach
    void startServer() throws IOException {
        body = largeSummaries(DataSize.ofKilobytes(400));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/summaries", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sharedRestClientDecodesPayloadsAboveTheWebClientDefault() {
        assertThat(body.length()).isGreaterThan(256 * 1024);

        WakaTimeSummaryResponse response = new GithubConfig().webClientBuilder().clone()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .build()
                .get().uri("/summaries")
                .retrieve()
                .bodyToMono(WakaTimeSummaryResponse.class)
                .block(Duration.ofSeconds(10));

        assertThat(response).isNotNull();
        assertThat(response.data()).hasSize(8);
        assertThat(response.data().getLast().grandTotal().totalSeconds()).isEqualTo(5400.0);
    }

    /** Eight days in the shape WakaTime returns, padded with dependency entries up to {@code size}. */
    private static String largeSummaries(DataSize size) {
        int days = 8;
        long perDay = size.toBytes() / days;
        StringBuilder json = new StringBuilder("{\"data\":[");
        for (int day = 0; day < days; day++) {
            if (day > 0) json.append(',');
            StringBuilder deps = new StringBuilder();
            for (int i = 0; deps.length() < perDay; i++) {
                if (i > 0) deps.append(',');
                deps.append("{\"name\":\"dependency-").append(day).append('-').append(i)
                        .append("\",\"total_seconds\":12.5,\"percent\":0.1,\"text\":\"12 secs\"}");
            }
            json.append("{\"grand_total\":{\"total_seconds\":5400,\"text\":\"1 hr 30 mins\"},")
                    .append("\"range\":{\"date\":\"2026-12-0").append(day + 1).append("\"},")
                    .append("\"languages\":[{\"name\":\"Java\",\"total_seconds\":5400,\"percent\":100,")
                    .append("\"text\":\"1 hr 30 mins\"}],")
                    .append("\"dependencies\":[").append(deps).append("]}");
        }
        return json.append("]}").toString();
    }
}
