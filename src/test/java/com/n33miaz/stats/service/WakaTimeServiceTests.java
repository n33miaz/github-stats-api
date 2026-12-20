package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.config.WakaTimeOAuthProperties;
import com.n33miaz.stats.dto.WakaTimeAllTimeResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class WakaTimeServiceTests {

    private static final String FAKE_KEY = "waka_00000000-test-key";
    private static final String TOKEN_URL = "https://oauth.example.test/oauth/token";
    private static final String BASIC = "Basic " + Base64.getEncoder()
            .encodeToString(FAKE_KEY.getBytes(StandardCharsets.UTF_8));
    private static final String ALL_TIME_JSON = "{\"data\":{\"text\":\"12 hrs 34 mins\",\"total_seconds\":45240}}";
    private static final String SUMMARY_JSON = summary("{\"total_seconds\":1800,\"text\":\"30 mins\"}");

    private final List<ClientRequest> requests = new CopyOnWriteArrayList<>();
    private final List<String> tokenBodies = new CopyOnWriteArrayList<>();
    private final Deque<ClientResponse> tokenResponses = new ConcurrentLinkedDeque<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-06-01T12:00:00Z"));
    private Function<String, ClientResponse> apiResponder = auth -> json(HttpStatus.OK, "{}");
    private Function<ClientRequest, Mono<ClientResponse>> apiExchange = request ->
            Mono.just(apiResponder.apply(request.headers().getFirst(HttpHeaders.AUTHORIZATION)));
    private Function<Integer, Mono<ClientResponse>> tokenResponder = n -> Mono.just(tokenResponses.isEmpty()
            ? json(HttpStatus.INTERNAL_SERVER_ERROR, "{}")
            : tokenResponses.poll());

    private final ExchangeFunction stub = request -> {
        requests.add(request);
        if (request.url().toString().equals(TOKEN_URL)) {
            tokenBodies.add(bodyOf(request));
            return tokenResponder.apply(tokenBodies.size());
        }
        return apiExchange.apply(request);
    };

    private WakaTimeService newService() {
        WakaTimeService service = new WakaTimeService(WebClient.builder().exchangeFunction(stub), clock);
        ReflectionTestUtils.setField(service, "apiKey", FAKE_KEY);
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        return service;
    }

    private WakaTimeService newServiceWithOAuth(WakaTimeOAuthProperties properties) {
        WakaTimeService service = newService();
        WakaTimeTokenProvider provider = new WakaTimeTokenProvider(
                properties, WebClient.builder().exchangeFunction(stub), clock);
        ReflectionTestUtils.setField(service, "tokenProvider", provider);
        return service;
    }

    private static WakaTimeOAuthProperties configuredOAuth() {
        WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties();
        properties.setClientId("client-id-test");
        properties.setClientSecret("client-secret-test");
        properties.setRefreshToken("refresh-token-initial");
        properties.setTokenUrl(TOKEN_URL);
        return properties;
    }

    private static ClientResponse json(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static ClientResponse token(String access, String refresh, long expiresIn) {
        return json(HttpStatus.OK, "{\"access_token\":\"" + access + "\",\"refresh_token\":\"" + refresh
                + "\",\"expires_in\":" + expiresIn + ",\"token_type\":\"bearer\"}");
    }

    private static String summary(String grandTotal) {
        return "{\"data\":[{\"grand_total\":" + grandTotal + ",\"range\":{\"date\":\"2026-06-01\"}}]}";
    }

    private static String bodyOf(ClientRequest request) {
        MockClientHttpRequest mock = new MockClientHttpRequest(HttpMethod.POST, request.url());
        request.writeTo(mock, ExchangeStrategies.withDefaults()).block();
        return URLDecoder.decode(mock.getBodyAsString().block(), StandardCharsets.UTF_8);
    }

    private List<String> apiAuthorizations() {
        return requests.stream()
                .filter(r -> !r.url().toString().equals(TOKEN_URL))
                .map(r -> r.headers().getFirst(HttpHeaders.AUTHORIZATION))
                .toList();
    }

    @Test
    void summariesRequestSendsEncodedTimezoneMatchingDateRange() {
        WakaTimeService service = newService();
        apiResponder = auth -> json(HttpStatus.OK, SUMMARY_JSON);
        var requestTime = java.time.ZonedDateTime.of(2026, 6, 1, 23, 30, 0, 0, ZoneId.of("America/Sao_Paulo"));

        service.getDailySummaries("someuser", 7, requestTime).block();

        String query = requests.getFirst().url().getRawQuery();
        assertThat(query).contains("timezone=America%2FSao_Paulo");
        assertThat(query).contains("start=2026-05-25").contains("end=2026-06-01");
    }

    @Test
    void requestsCarryKeyInAuthorizationHeaderOnly() {
        WakaTimeService service = newService();

        service.getDailySummaries("someuser", 7).block();
        service.getAllTimeStats("someuser").block();
        service.getWeeklyStats("someuser").block();

        assertThat(requests).hasSize(3);
        for (ClientRequest request : requests) {
            String url = request.url().toString();
            assertThat(request.headers().getFirst(HttpHeaders.AUTHORIZATION)).as(url).isEqualTo(BASIC);
            assertThat(url).as(url).doesNotContain("api_key").doesNotContain(FAKE_KEY);
        }
    }

    @Test
    void unconfiguredOAuthKeepsApiKeyPathAndNeverCallsTokenEndpoint() {
        WakaTimeOAuthProperties empty = new WakaTimeOAuthProperties();
        empty.setTokenUrl(TOKEN_URL);
        WakaTimeService service = newServiceWithOAuth(empty);

        service.getDailySummaries("someuser", 7).block();
        service.getAllTimeStats("someuser").block();
        service.getWeeklyStats("someuser").block();

        assertThat(tokenBodies).isEmpty();
        assertThat(apiAuthorizations()).hasSize(3).containsOnly(BASIC);
    }

    @Test
    void configuredOAuthUsesBearerTokenAndReusesIt() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiExchange = request -> Mono.just(json(HttpStatus.OK,
                request.url().getPath().endsWith("/all_time_since_today") ? ALL_TIME_JSON
                        : "{\"data\":{\"languages\":[],\"editors\":[],\"human_readable_total\":\"0 secs\"}}"));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        service.getAllTimeStats("someuser").block();
        service.getWeeklyStats("someuser").block();

        assertThat(tokenBodies).hasSize(1);
        assertThat(tokenBodies.get(0))
                .contains("grant_type=refresh_token")
                .contains("refresh_token=refresh-token-initial")
                .contains("client_id=client-id-test");
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", "Bearer access-1");
    }

    @Test
    void renewsAccessTokenOnExpiryWithNewestRefreshToken() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        tokenResponses.add(token("access-2", "refresh-3", 3600));
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        service.refreshAllTimeStats("someuser").block();
        clock.advance(Duration.ofHours(2));
        service.refreshAllTimeStats("someuser").block();

        assertThat(tokenBodies).hasSize(2);
        assertThat(tokenBodies.get(1)).contains("refresh_token=refresh-2");
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", "Bearer access-2");
    }

    @Test
    void tokenEndpointFailureFallsBackToApiKey() {
        tokenResponses.add(json(HttpStatus.BAD_REQUEST, "{\"error\":\"invalid_grant\"}"));
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        WakaTimeService.Timed<WakaTimeAllTimeResponse> result = service.getAllTimeStats("someuser").block();

        assertThat(result).isNotNull();
        assertThat(result.data().data().text()).isEqualTo("12 hrs 34 mins");
        assertThat(tokenBodies).hasSize(1);
        assertThat(apiAuthorizations()).containsExactly(BASIC);
    }

    @Test
    void basicHasItsOwnTimeoutAfterSlowOAuth() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiExchange = request -> BASIC.equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION))
                ? Mono.delay(Duration.ofSeconds(4)).map(ignored -> json(HttpStatus.OK, ALL_TIME_JSON))
                : Mono.never();
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        StepVerifier.withVirtualTime(() -> service.getAllTimeStats("someuser"))
                .thenAwait(Duration.ofSeconds(9))
                .assertNext(result -> assertThat(result.data().data().text()).isEqualTo("12 hrs 34 mins"))
                .expectComplete()
                .verify(Duration.ofSeconds(3));
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"data\":null}", "{\"data\":{\"text\":\"0 secs\",\"is_up_to_date\":false}}",
            "{\"data\":{\"text\":\"0 secs\",\"percent_calculated\":25}}", "{\"data\":{}}"})
    void unusableOAuthDataFallsBackAndPreservesShadowCache(String unusable) {
        var caches = new ConcurrentMapCacheManager();
        var fresh = caches.getCache(CacheConfig.WAKATIME_ALL_TIME);
        var shadow = caches.getCache(CacheConfig.WAKATIME_ALL_TIME_FALLBACK);
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        var previous = service.getAllTimeStats("someuser").block();
        fresh.evict("someuser");
        clock.advance(Duration.ofMinutes(1));
        requests.clear();
        apiResponder = auth -> json(HttpStatus.OK, unusable);

        assertThat(service.getAllTimeStats("someuser").block()).isSameAs(previous);
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
        assertThat(fresh.get("someuser")).isNull();
        assertThat(shadow.get("someuser").get()).isSameAs(previous);

        apiResponder = auth -> json(HttpStatus.OK, BASIC.equals(auth) ? ALL_TIME_JSON : unusable);
        var updated = service.getAllTimeStats("someuser").block();
        assertThat(updated).isNotNull();
        assertThat(updated.fetchedAt()).isEqualTo(clock.instant());
        assertThat(updated.data().data().text()).isEqualTo("12 hrs 34 mins");
        assertThat(fresh.get("someuser").get()).isSameAs(updated);
        assertThat(shadow.get("someuser").get()).isSameAs(updated);
    }

    @Test
    void acceptedOAuthResponseFallsBackToBasicWhileStatsArePending() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiResponder = auth -> BASIC.equals(auth) ? json(HttpStatus.OK, ALL_TIME_JSON)
                : json(HttpStatus.ACCEPTED, "{\"data\":{\"text\":\"0 secs\"}}");
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        var result = service.getAllTimeStats("someuser").block();

        assertThat(result).isNotNull();
        assertThat(result.data().data().text()).isEqualTo("12 hrs 34 mins");
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
    }

    @Test
    void weeklyStatsTriesBasicWhenOAuthOmitsLanguages() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiResponder = auth -> json(HttpStatus.OK, BASIC.equals(auth)
                ? "{\"data\":{\"languages\":[{\"name\":\"Java\"}]}}" : "{\"data\":{\"editors\":[]}}");
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        var result = service.getWeeklyStats("someuser").block();

        assertThat(result.data().data().languages()).singleElement().satisfies(
                language -> assertThat(language.name()).isEqualTo("Java"));
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);

        requests.clear();
        apiResponder = auth -> json(HttpStatus.OK, "{\"data\":{\"languages\":[]}}");
        assertThat(service.getWeeklyStats("another-user").block().data().data().languages()).isEmpty();
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1");
    }

    @Test
    void emptySummariesTryBasicAndPreserveShadowCache() {
        var caches = new ConcurrentMapCacheManager();
        var fresh = caches.getCache(CacheConfig.WAKATIME_SUMMARY);
        var shadow = caches.getCache(CacheConfig.WAKATIME_SUMMARY_FALLBACK);
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        apiResponder = auth -> json(HttpStatus.OK, SUMMARY_JSON);
        String freshKey = "someuser:7:" + clock.getZone() + ":" + java.time.LocalDate.now(clock);
        String shadowKey = "someuser:7:" + clock.getZone();
        var previous = service.getDailySummaries("someuser", 7).block();
        fresh.evict(freshKey);
        requests.clear();
        apiResponder = auth -> json(HttpStatus.OK, "{\"data\":[]}");

        assertThat(service.getDailySummaries("someuser", 7).block()).isSameAs(previous);
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
        assertThat(fresh.get(freshKey)).isNull();
        assertThat(shadow.get(shadowKey).get()).isSameAs(previous);
    }

    @Test
    void graphSummariesTryBasicWhenOAuthOmitsSecondsAndAcceptExplicitZero() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiResponder = auth -> json(HttpStatus.OK, summary(BASIC.equals(auth)
                ? "{\"total_seconds\":0}" : "{\"text\":\"30 mins\"}"));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        var result = service.getDailySummaries("someuser", 7).block();

        assertThat(result.data().data().getFirst().grandTotal().totalSeconds()).isEqualTo(0.0);
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
    }

    @Test
    void streakSummariesTryBasicWhenOAuthOmitsDisplayText() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        apiResponder = auth -> json(HttpStatus.OK, summary(BASIC.equals(auth)
                ? "{\"text\":\"0 secs\"}" : "{\"total_seconds\":1800}"));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        var result = service.getDailySummaries("someuser", 0).block();

        assertThat(result.data().data().getLast().grandTotal().text()).isEqualTo("0 secs");
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC);
    }

    @Test
    void failedRenewalReusesValidTokenUntilItExpires() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        tokenResponses.add(json(HttpStatus.INTERNAL_SERVER_ERROR, "{}"));
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        var properties = configuredOAuth();
        properties.setRenewBefore(Duration.ofMinutes(1));
        WakaTimeService service = newServiceWithOAuth(properties);
        service.getAllTimeStats("first-user").block();
        clock.advance(Duration.ofSeconds(3570));

        service.getAllTimeStats("renewal-user").block();
        service.getAllTimeStats("cooldown-user").block();
        clock.advance(Duration.ofSeconds(30));
        service.getAllTimeStats("after-expiry").block();

        assertThat(tokenBodies).hasSize(2);
        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", "Bearer access-1", "Bearer access-1", BASIC);
    }

    @Test
    void rejectedBearerFallsBackToApiKeyAndRenewsNextTime() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        tokenResponses.add(token("access-2", "refresh-3", 3600));
        apiResponder = auth -> "Bearer access-1".equals(auth)
                ? json(HttpStatus.UNAUTHORIZED, "{}")
                : json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        assertThat(service.getAllTimeStats("someuser").block()).isNotNull();
        clock.advance(new WakaTimeOAuthProperties().getRetryAfterFailure().plusSeconds(1));
        service.refreshAllTimeStats("someuser").block();

        assertThat(apiAuthorizations()).containsExactly("Bearer access-1", BASIC, "Bearer access-2");
    }

    @Test
    void rejectedFreshTokenDoesNotTriggerAnExchangePerRequest() {
        tokenResponder = n -> Mono.just(token("access-" + n, "refresh-" + (n + 1), 3600));
        apiResponder = auth -> auth.startsWith("Bearer ")
                ? json(HttpStatus.UNAUTHORIZED, "{}")
                : json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        for (int i = 0; i < 10; i++) {
            assertThat(service.getAllTimeStats("user-" + i).block()).as("user-" + i).isNotNull();
        }

        assertThat(tokenBodies).hasSize(1);
        assertThat(apiAuthorizations()).containsOnlyOnce("Bearer access-1").doesNotContain("Bearer access-2");

        clock.advance(new WakaTimeOAuthProperties().getRetryAfterFailure().plusSeconds(1));
        assertThat(service.getAllTimeStats("user-later").block()).isNotNull();

        assertThat(tokenBodies).hasSize(2);
        assertThat(tokenBodies.get(1)).contains("refresh_token=refresh-2");
    }

    @Test
    void revokedOlderTokenIsRenewedWithASingleExchange() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        tokenResponses.add(token("access-2", "refresh-3", 3600));
        boolean[] revoked = {false};
        apiResponder = auth -> revoked[0] && "Bearer access-1".equals(auth)
                ? json(HttpStatus.UNAUTHORIZED, "{}")
                : json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());

        service.refreshAllTimeStats("someuser").block();
        clock.advance(Duration.ofMinutes(10));
        revoked[0] = true;
        assertThat(service.getAllTimeStats("other-user").block()).isNotNull();
        service.refreshAllTimeStats("someuser").block();
        service.refreshAllTimeStats("someuser").block();

        assertThat(tokenBodies).hasSize(2);
        assertThat(tokenBodies.get(1)).contains("refresh_token=refresh-2");
        assertThat(apiAuthorizations()).containsExactly(
                "Bearer access-1", "Bearer access-1", BASIC, "Bearer access-2", "Bearer access-2");
    }

    @Test
    void slowTokenResponseIsKeptAfterTheRequestTimesOut() {
        Sinks.One<ClientResponse> pending = Sinks.one();
        tokenResponder = n -> pending.asMono();
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        WakaTimeOAuthProperties properties = configuredOAuth();
        properties.setAttemptTimeout(Duration.ofMillis(100));
        WakaTimeService service = newServiceWithOAuth(properties);

        for (int i = 0; i < 3; i++) {
            assertThat(service.getAllTimeStats("user-" + i).block()).as("user-" + i).isNotNull();
        }
        assertThat(tokenBodies).hasSize(1);
        assertThat(apiAuthorizations()).containsOnly(BASIC);

        pending.tryEmitValue(token("access-1", "refresh-2", 3600));
        assertThat(service.getAllTimeStats("user-later").block()).isNotNull();

        assertThat(tokenBodies).hasSize(1);
        assertThat(apiAuthorizations()).endsWith("Bearer access-1");
    }

    @Test
    void cancelledCallerNeitherRestartsNorDiscardsTheExchange() {
        Sinks.One<ClientResponse> pending = Sinks.one();
        tokenResponder = n -> pending.asMono();
        WakaTimeTokenProvider provider = new WakaTimeTokenProvider(
                configuredOAuth(), WebClient.builder().exchangeFunction(stub), clock);

        for (int i = 0; i < 3; i++) {
            provider.accessToken().subscribe().dispose();
        }
        assertThat(tokenBodies).hasSize(1);

        pending.tryEmitValue(token("access-1", "refresh-2", 3600));

        assertThat(provider.accessToken().block(Duration.ofSeconds(5))).isEqualTo("access-1");
        assertThat(tokenBodies).hasSize(1);

        clock.advance(Duration.ofHours(2));
        provider.accessToken().block(Duration.ofSeconds(5));
        assertThat(tokenBodies).hasSize(2);
        assertThat(tokenBodies.get(1)).contains("refresh_token=refresh-2");
    }

    @Test
    void noContentTokenResponseIsNotRetriedImmediately() {
        assertEmptyTokenResponseIsExchangedOnce(ClientResponse.create(HttpStatus.NO_CONTENT).build());
    }

    @Test
    void bodylessOkTokenResponseIsNotRetriedImmediately() {
        assertEmptyTokenResponseIsExchangedOnce(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build());
    }

    private void assertEmptyTokenResponseIsExchangedOnce(ClientResponse response) {
        tokenResponder = n -> Mono.just(n == 1 ? response : token("access-2", "refresh-3", 3600));
        WakaTimeTokenProvider provider = new WakaTimeTokenProvider(
                configuredOAuth(), WebClient.builder().exchangeFunction(stub), clock);

        assertThat(provider.accessToken().block()).isNull();
        assertThat(provider.accessToken().block()).isNull();

        assertThat(tokenBodies).hasSize(1);

        clock.advance(Duration.ofMinutes(2));
        assertThat(provider.accessToken().block()).isNull();
        assertThat(tokenBodies).hasSize(1);

        clock.advance(Duration.ofMinutes(3).plusSeconds(1));
        assertThat(provider.accessToken().block()).isEqualTo("access-2");
        assertThat(tokenBodies).hasSize(2);
    }

    @Test
    void plainHttpTokenUrlKeepsApiKeyPathAndSendsNoCredentials() {
        WakaTimeOAuthProperties properties = configuredOAuth();
        properties.setTokenUrl("http://oauth.example.test/oauth/token");
        WakaTimeService service = newServiceWithOAuth(properties);

        service.getAllTimeStats("someuser").block();

        assertThat(requests).extracting(r -> r.url().getScheme()).containsOnly("https");
        assertThat(apiAuthorizations()).containsExactly(BASIC);
    }

    @Test
    void dataAgeNoticeOnlyForDataOlderThanThreshold() {
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "noticeZone", ZoneId.of("UTC"));
        Instant now = clock.instant();

        assertThat(service.dataAgeNotice(new WakaTimeService.Timed<>("x", now.minus(Duration.ofHours(25)))))
                .isEqualTo("data from 2026-05-31");
        assertThat(service.dataAgeNotice(new WakaTimeService.Timed<>("x", now.minus(Duration.ofHours(23)))))
                .isNull();
        assertThat(service.dataAgeNotice(null)).isNull();
    }

    @Test
    void dataAgeNoticeDatesInTheAppZoneByDefault() {
        WakaTimeService service = newService();
        Instant lateEvening = Instant.parse("2026-05-02T01:00:00Z");

        assertThat(service.dataAgeNotice(new WakaTimeService.Timed<>("x", lateEvening)))
                .isEqualTo("data from 2026-05-01");
    }

    @Test
    void servedShadowDataCarriesItsOriginalFetchTime() {
        apiResponder = auth -> json(HttpStatus.OK, ALL_TIME_JSON);
        ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager();
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "cacheManager", caches);

        service.refreshAllTimeStats("someuser").block();
        caches.getCache(com.n33miaz.stats.config.CacheConfig.WAKATIME_ALL_TIME).clear();
        clock.advance(Duration.ofDays(3));
        apiResponder = auth -> json(HttpStatus.UNAUTHORIZED, "{}");

        WakaTimeService.Timed<WakaTimeAllTimeResponse> served = service.getAllTimeStats("someuser").block();

        assertThat(served).isNotNull();
        assertThat(service.dataAgeNotice(served)).isEqualTo("data from 2026-06-01");
    }

    // Mirrors wakatime.com: the key reads its owner through /users/current, while /users/<name>
    // only serves what that profile publishes (recorded: 400 for last_7_days, 401 for all time).
    private Mono<ClientResponse> wakaTimeLikeApi(ClientRequest request) {
        String path = request.url().getPath();
        if (!path.startsWith("/api/v1/users/current/")) {
            return Mono.just(path.endsWith("/stats/last_7_days")
                    ? json(HttpStatus.BAD_REQUEST, "{\"error\":\"Time range not matching user's public stats range.\"}")
                    : json(HttpStatus.UNAUTHORIZED, "{\"error\":\"Unauthorized\"}"));
        }
        String auth = request.headers().getFirst(HttpHeaders.AUTHORIZATION);
        if (!BASIC.equals(auth) && !"Bearer access-1".equals(auth)) {
            return Mono.just(json(HttpStatus.UNAUTHORIZED, "{}"));
        }
        if (path.endsWith("/stats/last_7_days")) {
            return Mono.just(json(HttpStatus.OK,
                    "{\"data\":{\"languages\":[{\"name\":\"Java\",\"percent\":100.0,\"total_seconds\":3600}]}}"));
        }
        if (path.endsWith("/all_time_since_today")) return Mono.just(json(HttpStatus.OK, ALL_TIME_JSON));
        return Mono.just(json(HttpStatus.OK, SUMMARY_JSON));
    }

    private List<String> apiPaths() {
        return requests.stream()
                .filter(r -> !r.url().toString().equals(TOKEN_URL))
                .map(r -> r.url().getPath())
                .toList();
    }

    private static void assertOwnerDataServed(WakaTimeService service, String user) {
        var weekly = service.getWeeklyStats(user).block();
        var allTime = service.getAllTimeStats(user).block();
        var today = service.getDailySummaries(user, 0).block();

        assertThat(weekly).isNotNull();
        assertThat(weekly.data().data().languages()).isNotEmpty();
        assertThat(allTime).isNotNull();
        assertThat(allTime.data().data().text()).isEqualTo("12 hrs 34 mins");
        assertThat(today).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"n33miaz", "N33miaz"})
    void keyOwnerIsReadThroughCurrentUser(String user) {
        WakaTimeService service = newService();
        apiExchange = this::wakaTimeLikeApi;

        assertOwnerDataServed(service, user);

        assertThat(apiPaths()).containsExactly(
                "/api/v1/users/current/stats/last_7_days",
                "/api/v1/users/current/all_time_since_today",
                "/api/v1/users/current/summaries");
    }

    @Test
    void keyOwnerIsReadThroughCurrentUserOverOAuth() {
        tokenResponses.add(token("access-1", "refresh-2", 3600));
        WakaTimeService service = newServiceWithOAuth(configuredOAuth());
        apiExchange = this::wakaTimeLikeApi;

        assertOwnerDataServed(service, "n33miaz");

        assertThat(apiAuthorizations()).containsOnly("Bearer access-1");
        assertThat(apiPaths()).allMatch(path -> path.startsWith("/api/v1/users/current/"));
    }

    @Test
    void keyOwnerCacheKeepsTheUsername() {
        WakaTimeService service = newService();
        ConcurrentMapCacheManager caches = new ConcurrentMapCacheManager();
        ReflectionTestUtils.setField(service, "cacheManager", caches);
        apiExchange = this::wakaTimeLikeApi;

        service.refreshWeeklyStats("n33miaz").block();
        service.getWeeklyStats("n33miaz").block();

        assertThat(caches.getCache(CacheConfig.WAKATIME_STATS).get("n33miaz")).isNotNull();
        assertThat(caches.getCache(CacheConfig.WAKATIME_STATS).get("current")).isNull();
        assertThat(apiPaths()).hasSize(1);
    }

    @Test
    void otherUsersKeepTheirOwnPath() {
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "keyOwner", "n33miaz");
        apiExchange = this::wakaTimeLikeApi;

        assertThat(service.getWeeklyStats("someone-else").block()).isNull();

        assertThat(apiPaths()).containsExactly("/api/v1/users/someone-else/stats/last_7_days");
    }

    @Test
    void kelvinSignDoesNotMatchTheKeyOwner() {
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "keyOwner", "kevin-demo");
        apiExchange = this::wakaTimeLikeApi;

        service.getWeeklyStats("\u212Aevin-demo").block();

        assertThat(apiPaths()).hasSize(1);
        assertThat(apiPaths().get(0)).doesNotContain("/users/current/");
    }

    @Test
    void configuredKeyOwnerIsReadThroughCurrentUser() {
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "keyOwner", "other-owner");
        apiExchange = this::wakaTimeLikeApi;

        assertOwnerDataServed(service, "other-owner");
        assertThat(service.getWeeklyStats("n33miaz").block()).isNull();

        assertThat(apiPaths()).last().isEqualTo("/api/v1/users/n33miaz/stats/last_7_days");
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "\n", "\r\n", "\t"})
    void apiKeyIgnoresSurroundingWhitespace(String padding) {
        WakaTimeService service = newService();
        ReflectionTestUtils.setField(service, "apiKey", padding + FAKE_KEY + padding);
        apiResponder = auth -> BASIC.equals(auth)
                ? json(HttpStatus.OK, ALL_TIME_JSON) : json(HttpStatus.UNAUTHORIZED, "{}");

        assertThat(service.getAllTimeStats("someuser").block()).isNotNull();

        assertThat(apiAuthorizations()).containsExactly(BASIC);
    }

    private static final String PERSONAL_TOKEN = "waka_tok_00000000-personal-test";
    private static final String API_KEY_REJECTED =
            "{\"error\":\"API Keys are only for plugins, use your personal oauth token\"}";

    private static WakaTimeOAuthProperties personalToken(String token) {
        WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties();
        properties.setAccessToken(token);
        return properties;
    }

    /** WakaTime as it answers since API keys became write-only: reads need the OAuth token. */
    private Mono<ClientResponse> wakaTimeRejectingApiKeys(ClientRequest request) {
        String auth = request.headers().getFirst(HttpHeaders.AUTHORIZATION);
        if (BASIC.equals(auth)) return Mono.just(json(HttpStatus.FORBIDDEN, API_KEY_REJECTED));
        if (!("Bearer " + PERSONAL_TOKEN).equals(auth)) return Mono.just(json(HttpStatus.UNAUTHORIZED, "{}"));
        String path = request.url().getPath();
        if (path.endsWith("/stats/last_7_days")) {
            return Mono.just(json(HttpStatus.OK,
                    "{\"data\":{\"languages\":[{\"name\":\"Java\",\"percent\":100.0,\"total_seconds\":3600}]}}"));
        }
        if (path.endsWith("/all_time_since_today")) return Mono.just(json(HttpStatus.OK, ALL_TIME_JSON));
        return Mono.just(json(HttpStatus.OK, SUMMARY_JSON));
    }

    @Test
    void personalAccessTokenReadsWeeklyFocusAndTimeBadgesWithoutExchange() {
        WakaTimeService service = newServiceWithOAuth(personalToken(System.lineSeparator() + PERSONAL_TOKEN + " "));
        apiExchange = this::wakaTimeRejectingApiKeys;

        assertOwnerDataServed(service, "n33miaz");

        assertThat(tokenBodies).isEmpty();
        assertThat(apiAuthorizations()).hasSize(3).containsOnly("Bearer " + PERSONAL_TOKEN);
        assertThat(apiPaths()).containsExactly(
                "/api/v1/users/current/stats/last_7_days",
                "/api/v1/users/current/all_time_since_today",
                "/api/v1/users/current/summaries");
    }

    @Test
    void personalAccessTokenWinsOverRefreshToken() {
        WakaTimeOAuthProperties properties = configuredOAuth();
        properties.setAccessToken(PERSONAL_TOKEN);
        WakaTimeService service = newServiceWithOAuth(properties);
        apiExchange = this::wakaTimeRejectingApiKeys;

        assertThat(service.getAllTimeStats("n33miaz").block()).isNotNull();

        assertThat(tokenBodies).isEmpty();
        assertThat(apiAuthorizations()).containsExactly("Bearer " + PERSONAL_TOKEN);
    }

    @Test
    void rejectedPersonalTokenFallsBackToApiKeyAndIsRetriedAfterTheBackOff() {
        WakaTimeService service = newServiceWithOAuth(personalToken(PERSONAL_TOKEN));
        apiResponder = auth -> BASIC.equals(auth)
                ? json(HttpStatus.OK, ALL_TIME_JSON) : json(HttpStatus.UNAUTHORIZED, "{}");

        service.refreshAllTimeStats("n33miaz").block();
        service.refreshAllTimeStats("n33miaz").block();
        clock.advance(new WakaTimeOAuthProperties().getRetryAfterFailure().plusSeconds(1));
        service.refreshAllTimeStats("n33miaz").block();

        assertThat(tokenBodies).isEmpty();
        assertThat(apiAuthorizations()).containsExactly(
                "Bearer " + PERSONAL_TOKEN, BASIC, BASIC, "Bearer " + PERSONAL_TOKEN, BASIC);
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
