package com.n33miaz.stats.config;

import com.n33miaz.stats.limit.UpstreamBudget;
import io.netty.channel.ChannelOption;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.WriteTimeoutHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.util.unit.DataSize;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Configuration
public class GithubConfig {

    /** Largest response body the REST clients buffer; busy WakaTime weeks exceed the 256 KB WebClient default. */
    static final String DEFAULT_MAX_IN_MEMORY_SIZE = "4MB";

    @Value("${github.token}")
    private String githubToken;

    @Value("${github.graphql-url:https://api.github.com/graphql}")
    private String graphqlUrl;
    @Value("${http.client.max-in-memory-size:" + DEFAULT_MAX_IN_MEMORY_SIZE + "}")
    private DataSize maxInMemorySize = DataSize.parse(DEFAULT_MAX_IN_MEMORY_SIZE);

    @Bean
    public WebClient githubWebClient(UpstreamBudget budget) {
        ConnectionProvider provider = ConnectionProvider.builder("custom")
                .maxConnections(50)
                .maxIdleTime(Duration.ofSeconds(20))
                .maxLifeTime(Duration.ofSeconds(60))
                .pendingAcquireTimeout(Duration.ofSeconds(60))
                .evictInBackground(Duration.ofSeconds(120))
                .build();

        HttpClient httpClient = HttpClient.create(provider)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10000)
                .responseTimeout(Duration.ofSeconds(10))
                .doOnConnected(conn -> conn.addHandlerLast(new ReadTimeoutHandler(10, TimeUnit.SECONDS))
                        .addHandlerLast(new WriteTimeoutHandler(10, TimeUnit.SECONDS)));

        return WebClient.builder()
                .baseUrl(graphqlUrl)
                .defaultHeader("Authorization", "Bearer " + githubToken)
                .defaultHeader("Content-Type", "application/json")
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .filter(budget.meter(UpstreamBudget.Provider.GITHUB, graphqlUrl))
                .build();
    }

    @Bean
    public WebClient.Builder webClientBuilder() {
        ConnectionProvider provider = ConnectionProvider.builder("rest-custom")
                .maxConnections(50)
                .maxIdleTime(Duration.ofSeconds(20))
                .maxLifeTime(Duration.ofSeconds(60))
                .build();

        HttpClient httpClient = HttpClient.create(provider)
                .responseTimeout(Duration.ofSeconds(10));

        int maxBytes = (int) Math.min(Integer.MAX_VALUE, maxInMemorySize.toBytes());
        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(maxBytes));
    }
}