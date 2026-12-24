package com.n33miaz.stats.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.RepoCardService;

import reactor.core.publisher.Mono;

/** The repository card over the real fallback cache, after the first answer has expired. */
class RepoCardFallbackTest {

    private static final String KEY = "demo-user/sample";
    private static final String FOUND = """
            {"data":{"repository":{"name":"sample","description":"A sample repository","stargazerCount":12,
              "forkCount":3,"primaryLanguage":{"name":"Java","color":"#b07219"}}}}
            """;
    private static final String NOT_FOUND = """
            {"data":{"repository":null},"errors":[{"type":"NOT_FOUND","path":["repository"]}]}
            """;

    private final ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager(CacheConfig.GITHUB_REPO,
            CacheConfig.GITHUB_REPO_FALLBACK);
    private final GithubService githubService = new GithubService(WebClient.builder(), "test-token",
            Clock.systemUTC());
    private final RepoCardController controller = new RepoCardController(new RepoCardService(), githubService,
            new CardCacheProperties(), new BorderPolicy(false));

    private HttpStatus status = HttpStatus.OK;
    private String body = FOUND;

    @BeforeEach
    void readTheRepositoryOnceAndExpireIt() {
        ReflectionTestUtils.setField(githubService, "cacheManager", caches);
        ReflectionTestUtils.setField(githubService, "webClient", WebClient.builder()
                .exchangeFunction(request -> Mono.just(ClientResponse.create(status)
                        .header("Content-Type", "application/json").body(body).build()))
                .build());
        assertThat(card().getBody()).contains(">A sample repository<");
        caches.getCache(CacheConfig.GITHUB_REPO).evict(KEY);
    }

    @Test
    void aRepositoryThatCanNoLongerBeReadGivesTheNeutralCard() {
        body = NOT_FOUND;

        ResponseEntity<String> response = card();

        assertThat(response.getBody()).contains(">Repository unavailable<").doesNotContain("sample");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=60");
    }

    @Test
    void anOutageKeepsTheLastKnownCard() {
        status = HttpStatus.BAD_GATEWAY;

        ResponseEntity<String> response = card();

        assertThat(response.getBody()).contains(">A sample repository<");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("public, max-age=3600");
    }

    @Test
    void otherReadersOfTheRepositoryKeepTheirFallback() {
        body = NOT_FOUND;

        GithubResponse.Repository repository = githubService.fetchRepository("demo-user", "sample")
                .block(Duration.ofSeconds(2));

        assertThat(repository).isNotNull().extracting(GithubResponse.Repository::name).isEqualTo("sample");
    }

    private ResponseEntity<String> card() {
        return controller.getRepositoryCard("demo-user", "sample", null, null, null, null, null, null, null, null,
                null, null).block(Duration.ofSeconds(2));
    }
}
