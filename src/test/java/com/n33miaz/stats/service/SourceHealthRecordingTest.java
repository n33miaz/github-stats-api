package com.n33miaz.stats.service;

import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** What the services report to the tracker, with every upstream call stubbed. */
class SourceHealthRecordingTest {

    private static final String OWNER = "fixture-owner";
    private static final String GUEST = "fixture-guest";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final SourceHealthTracker tracker = new SourceHealthTracker(Clock.systemUTC(),
            StatusProperties.defaults(), new AllowedUsers(OWNER + "," + GUEST, "", 10));

    private HttpStatus status = HttpStatus.OK;
    private String body = "{}";

    /** When set, answers the REST commit search instead of {@link #status}. */
    private HttpStatus commitSearchStatus;

    private WebClient.Builder builder() {
        return WebClient.builder().exchangeFunction(request -> {
            boolean commitSearch = request.url().getPath().contains("/search/commits");
            HttpStatus answer = commitSearch && commitSearchStatus != null ? commitSearchStatus : status;
            return Mono.just(ClientResponse.create(answer)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(commitSearch ? "{\"total_count\":5}" : body)
                    .build());
        });
    }

    private static final String STATS_BODY = "{\"data\":{\"user\":{\"pullRequests\":{\"totalCount\":1},"
            + "\"issues\":{\"totalCount\":1},\"repositoriesContributedTo\":{\"totalCount\":1},"
            + "\"followers\":{\"totalCount\":1},\"contributionsCollection\":{\"contributionCalendar\":"
            + "{\"totalContributions\":1}},\"repositories\":{\"nodes\":[]}}}}";
    private static final String LASTFM_BODY = "{\"recenttracks\":{\"track\":[]},"
            + "\"topartists\":{\"artist\":[]},\"topalbums\":{\"album\":[]}}";

    private <T> T wired(T service) {
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        ReflectionTestUtils.setField(service, "sourceHealth", tracker);
        return service;
    }

    private WakaTimeService wakaTime() {
        WakaTimeService service = wired(new WakaTimeService(builder(), Clock.systemUTC()));
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        return service;
    }

    private LastFmService lastFm() {
        LastFmService service = wired(new LastFmService(builder()));
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        return service;
    }

    private GithubService github() {
        GithubService service = wired(new GithubService(builder(), "test-token", Clock.systemUTC()));
        ReflectionTestUtils.setField(service, "webClient", builder().build());
        return service;
    }

    private String statusOf(String source) {
        return tracker.report().sources().get(source).status();
    }

    @Test
    void wakaTimeRecordsSuccessAndFailureOfTheOwner() {
        WakaTimeService service = wakaTime();
        body = "{\"data\":{\"languages\":[]}}";
        service.getWeeklyStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("ok");

        status = HttpStatus.UNAUTHORIZED;
        service.getAllTimeStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("failing");
        assertThat(tracker.report().sources().get("wakatime").lastFailureAt()).isNotNull();
    }

    @Test
    void wakaTimeRecordsFailedRefresh() {
        status = HttpStatus.BAD_GATEWAY;
        wakaTime().refreshDailySummaries(OWNER, 7).block(TIMEOUT);

        assertThat(statusOf("wakatime")).isEqualTo("failing");
    }

    @Test
    void wakaTimeAllTimeRefreshRecoversAfterAFailure() {
        WakaTimeService service = wakaTime();
        status = HttpStatus.BAD_GATEWAY;
        service.refreshAllTimeStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("failing");

        status = HttpStatus.OK;
        body = "{\"data\":{\"text\":\"1 hr\"}}";
        service.refreshAllTimeStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("ok");
    }

    @Test
    void wakaTimeWeeklyRefreshRecoversAfterAFailure() {
        WakaTimeService service = wakaTime();
        status = HttpStatus.BAD_GATEWAY;
        service.refreshWeeklyStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("failing");

        status = HttpStatus.OK;
        body = "{\"data\":{\"languages\":[]}}";
        service.refreshWeeklyStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("ok");
    }

    @Test
    void wakaTimeRecordsTheKeyOwnerWhenItDiffersFromTheOwner() {
        SourceHealthTracker separate = new SourceHealthTracker(Clock.systemUTC(), StatusProperties.defaults(),
                new AllowedUsers("owner-demo,owner-waka", "owner-demo", 10, "owner-waka"));
        WakaTimeService service = wakaTime();
        ReflectionTestUtils.setField(service, "sourceHealth", separate);
        body = "{\"data\":{\"languages\":[]}}";
        service.refreshWeeklyStats("owner-waka").block(TIMEOUT);
        assertThat(separate.report().sources().get("wakatime").status()).isEqualTo("ok");

        status = HttpStatus.BAD_GATEWAY;
        service.refreshAllTimeStats("owner-demo").block(TIMEOUT);
        assertThat(separate.report().sources().get("wakatime").status()).isEqualTo("ok");
        service.refreshAllTimeStats("owner-waka").block(TIMEOUT);
        assertThat(separate.report().sources().get("wakatime").status()).isEqualTo("failing");

        GithubService github = github();
        ReflectionTestUtils.setField(github, "sourceHealth", separate);
        github.refreshContributions("owner-waka").block(TIMEOUT);
        assertThat(separate.report().sources().get("github").lastFailureAt()).isNull();
        github.refreshContributions("owner-demo").block(TIMEOUT);
        assertThat(separate.report().sources().get("github").status()).isEqualTo("failing");
    }

    @Test
    void visitorChosenWakaTimeInputIsIgnored() {
        status = HttpStatus.NOT_FOUND;
        WakaTimeService service = wakaTime();
        service.getAllTimeStats("someone-else").block(TIMEOUT);
        service.getWeeklyStats("someone-else").block(TIMEOUT);
        service.getDailySummaries(OWNER, 90).block(TIMEOUT);

        assertThat(tracker.report().sources().get("wakatime").lastFailureAt()).isNull();
    }

    @Test
    void githubRecordsFailuresOfTheOwner() {
        status = HttpStatus.UNAUTHORIZED;
        github().fetchContributions(OWNER).block(TIMEOUT);

        assertThat(statusOf("github")).isEqualTo("failing");
    }

    @Test
    void githubRecordsFailedRefresh() {
        status = HttpStatus.BAD_GATEWAY;
        github().refreshUserStats(OWNER).block(TIMEOUT);

        assertThat(statusOf("github")).isEqualTo("failing");
    }

    @Test
    void unknownRepositoryIsNotASourceFailure() {
        body = "{\"data\":{\"repository\":null}}";
        GithubService service = github();
        service.fetchRepository(OWNER, "missing").block(TIMEOUT);
        service.refreshRepository(OWNER, "missing").block(TIMEOUT);

        assertThat(tracker.report().sources().get("github").lastFailureAt()).isNull();
    }

    @Test
    void repositoryFailuresCountOnlyFromMaintenance() {
        status = HttpStatus.BAD_GATEWAY;
        GithubService service = github();
        service.fetchRepository(OWNER, "any").block(TIMEOUT);
        assertThat(tracker.report().sources().get("github").lastFailureAt()).isNull();

        service.refreshRepository(OWNER, "configured").block(TIMEOUT);
        assertThat(statusOf("github")).isEqualTo("failing");
    }

    @Test
    void lastFmRecordsFailuresOfTheOwnerOnly() {
        status = HttpStatus.FORBIDDEN;
        LastFmService service = lastFm();
        service.getDashboardData("someone-else", "7day").block(TIMEOUT);
        assertThat(tracker.report().sources().get("lastfm").lastFailureAt()).isNull();

        service.getDashboardData(OWNER, "7day").block(TIMEOUT);
        assertThat(statusOf("lastfm")).isEqualTo("failing");
    }

    @Test
    void lastFmRecordsFailedRefresh() {
        status = HttpStatus.BAD_GATEWAY;
        lastFm().refreshDashboardData(OWNER, "7day").block(TIMEOUT);

        assertThat(statusOf("lastfm")).isEqualTo("failing");
    }

    @Test
    void allowedGuestSuccessDoesNotHideOwnerFailure() {
        status = HttpStatus.BAD_GATEWAY;
        GithubService github = github();
        LastFmService lastFm = lastFm();
        github.refreshUserStats(OWNER).block(TIMEOUT);
        lastFm.refreshDashboardData(OWNER, "7day").block(TIMEOUT);
        assertThat(statusOf("github")).isEqualTo("failing");
        assertThat(statusOf("lastfm")).isEqualTo("failing");

        status = HttpStatus.OK;
        body = STATS_BODY;
        github.refreshUserStats(GUEST).block(TIMEOUT);
        body = LASTFM_BODY;
        lastFm.refreshDashboardData(GUEST, "7day").block(TIMEOUT);

        assertThat(statusOf("github")).isEqualTo("failing");
        assertThat(statusOf("lastfm")).isEqualTo("failing");
    }

    @Test
    void allowedGuestFailureIsNotASourceFailure() {
        status = HttpStatus.FORBIDDEN;
        lastFm().refreshDashboardData(GUEST, "7day").block(TIMEOUT);
        github().refreshUserStats(GUEST).block(TIMEOUT);

        assertThat(tracker.report().sources().get("lastfm").lastFailureAt()).isNull();
        assertThat(tracker.report().sources().get("github").lastFailureAt()).isNull();
    }

    @Test
    void failedCommitSearchIsNotHiddenByGraphQlSuccess() {
        body = STATS_BODY;
        commitSearchStatus = HttpStatus.BAD_GATEWAY;
        GithubService service = github();
        service.fetchUserStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("github")).isEqualTo("failing");

        commitSearchStatus = null;
        ReflectionTestUtils.setField(service, "cacheManager", new ConcurrentMapCacheManager());
        service.fetchUserStats(OWNER).block(TIMEOUT);
        assertThat(statusOf("github")).isEqualTo("ok");
    }

    @Test
    void languagesResponseWithoutDataIsAFailureAndKeepsTheCache() {
        body = "{\"data\":null}";
        GithubService service = github();
        service.refreshTopLanguages(OWNER).block(TIMEOUT);

        assertThat(statusOf("github")).isEqualTo("failing");
        var cacheManager = (ConcurrentMapCacheManager) ReflectionTestUtils.getField(service, "cacheManager");
        assertThat(cacheManager.getCache(com.n33miaz.stats.config.CacheConfig.GITHUB_LANGS).get(OWNER)).isNull();
    }

    @Test
    void lastFmErrorBodyWithSuccessStatusIsAFailure() {
        body = "{\"error\":6,\"message\":\"User not found\"}";
        LastFmService service = lastFm();
        ((Mono<?>) ReflectionTestUtils.invokeMethod(service, "getRecentTrackWithFallback", OWNER)).block(TIMEOUT);

        assertThat(statusOf("lastfm")).isEqualTo("failing");
    }

    @Test
    void lastFmSuccessForOnePeriodDoesNotClearAnotherPeriodFailure() {
        LastFmService service = lastFm();
        status = HttpStatus.BAD_GATEWAY;
        service.refreshDashboardData(OWNER, "7day").block(TIMEOUT);
        assertThat(statusOf("lastfm")).isEqualTo("failing");

        status = HttpStatus.OK;
        body = LASTFM_BODY;
        service.refreshDashboardData(OWNER, "overall").block(TIMEOUT);
        assertThat(statusOf("lastfm")).isEqualTo("failing");

        service.refreshDashboardData(OWNER, "7day").block(TIMEOUT);
        assertThat(statusOf("lastfm")).isEqualTo("ok");
    }

    @Test
    void wakaTimeSuccessForOneWindowDoesNotClearAnotherWindowFailure() {
        WakaTimeService service = wakaTime();
        status = HttpStatus.BAD_GATEWAY;
        service.refreshDailySummaries(OWNER, 7).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("failing");

        status = HttpStatus.OK;
        body = "{\"data\":[{\"grand_total\":{\"text\":\"1 hr\",\"total_seconds\":1},"
                + "\"range\":{\"date\":\"2026-12-06\"}}]}";
        service.refreshDailySummaries(OWNER, 0).block(TIMEOUT);
        assertThat(statusOf("wakatime")).isEqualTo("failing");
    }
}
