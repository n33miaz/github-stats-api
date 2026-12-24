package com.n33miaz.stats.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import com.n33miaz.stats.config.ShowcaseProperties;
import com.n33miaz.stats.limit.AllowedUsers;

import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class CacheMaintenanceServiceTest {

    private GithubService github;
    private WakaTimeService waka;
    private MusicService lastFm;
    private ShowcaseCatalog catalog;
    private CacheMaintenanceService service;

    @BeforeEach
    void setUp() {
        github = mock(GithubService.class);
        waka = mock(WakaTimeService.class);
        lastFm = mock(MusicService.class);
        when(github.refreshUserStats(anyString())).thenReturn(Mono.empty());
        when(github.refreshStreakStats(anyString())).thenReturn(Mono.empty());
        when(github.refreshTopLanguages(anyString())).thenReturn(Mono.empty());
        when(github.refreshContributions(anyString())).thenReturn(Mono.empty());
        when(github.refreshRepository(anyString(), anyString())).thenReturn(Mono.empty());
        when(waka.refreshAllTimeStats(anyString())).thenReturn(Mono.empty());
        when(waka.refreshDailySummaries(anyString(), anyInt())).thenReturn(Mono.empty());
        when(waka.refreshWeeklyStats(anyString())).thenReturn(Mono.empty());
        when(lastFm.refreshDashboardData(anyString(), anyString())).thenReturn(Mono.empty());

        service = new CacheMaintenanceService();
        ReflectionTestUtils.setField(service, "githubService", github);
        ReflectionTestUtils.setField(service, "wakaTimeService", waka);
        ReflectionTestUtils.setField(service, "musicService", lastFm);
        ReflectionTestUtils.setField(service, "allowedUsers", new AllowedUsers("owner-demo,guest-demo", "", 10));
        catalog = mock(ShowcaseCatalog.class);
        ReflectionTestUtils.setField(service, "showcaseCatalog", catalog);
    }

    @Test
    void warmUpRefreshesOnlyTheOwnerAndStartsWithIt() {
        when(catalog.warmupRepositories()).thenReturn(List.of());

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        InOrder order = inOrder(github, waka, lastFm);
        order.verify(github).refreshUserStats("owner-demo");
        order.verify(waka).refreshAllTimeStats("owner-demo");
        order.verify(lastFm).refreshDashboardData("owner-demo", "7day");
        verify(github, never()).refreshUserStats("guest-demo");
        verify(waka, never()).refreshAllTimeStats("guest-demo");
        verify(lastFm, never()).refreshDashboardData(eq("guest-demo"), anyString());
    }

    @Test
    void warmUpReadsWakaTimeAsTheKeyOwner() {
        when(catalog.warmupRepositories()).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "allowedUsers",
                new AllowedUsers("owner-demo,owner-waka", "owner-demo", 10, "Owner-Waka"));

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        verify(waka).refreshAllTimeStats("owner-waka");
        verify(waka).refreshDailySummaries("owner-waka", 0);
        verify(waka).refreshDailySummaries("owner-waka", 7);
        verify(waka).refreshWeeklyStats("owner-waka");
        verifyNoMoreInteractions(waka);
        verify(github).refreshUserStats("owner-demo");
        verify(github).refreshStreakStats("owner-demo");
        verify(github).refreshTopLanguages("owner-demo");
        verify(github).refreshContributions("owner-demo");
        verify(lastFm).refreshDashboardData("owner-demo", "7day");
    }

    @Test
    void warmUpKeepsTheOwnerWhenTheKeyOwnerIsNotServed() {
        when(catalog.warmupRepositories()).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "allowedUsers",
                new AllowedUsers("owner-demo,guest-demo", "", 10, "owner-waka"));

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        verify(waka).refreshAllTimeStats("owner-demo");
        verify(waka, never()).refreshAllTimeStats("owner-waka");
    }

    @Test
    void emptyListSkipsPinsAndKeepsOtherSteps() {
        when(catalog.warmupRepositories()).thenReturn(List.of());

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        verify(github, never()).refreshRepository(anyString(), anyString());
        verify(github).refreshUserStats(anyString());
        verify(waka).refreshAllTimeStats(anyString());
        verify(lastFm).refreshDashboardData(anyString(), eq("7day"));
    }

    @Test
    void filledListRefreshesPinsInOrderWithDelay() {
        when(catalog.warmupRepositories()).thenReturn(List.of(
                new ShowcaseCatalog.RepoRef("owner-a", "repo-a"),
                new ShowcaseCatalog.RepoRef("owner-b", "repo-b")));

        StepVerifier.withVirtualTime(() -> service.refreshPins())
                .expectSubscription()
                .expectNoEvent(Duration.ofMillis(900))
                .thenAwait(Duration.ofMillis(100))
                .expectNoEvent(Duration.ofMillis(1900))
                .thenAwait(Duration.ofMillis(100))
                .verifyComplete();

        InOrder order = inOrder(github);
        order.verify(github).refreshRepository("owner-a", "repo-a");
        order.verify(github).refreshRepository("owner-b", "repo-b");
    }

    @Test
    void filledListStillRunsOtherSteps() {
        when(catalog.warmupRepositories()).thenReturn(List.of(new ShowcaseCatalog.RepoRef("owner-a", "repo-a")));

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        verify(github).refreshRepository(any(), eq("repo-a"));
        verify(lastFm).refreshDashboardData(anyString(), eq("7day"));
    }

    @Test
    void warmUpIteratesTheConfiguredPresets() {
        ShowcaseProperties properties = new ShowcaseProperties("alpha", List.of(
                new ShowcaseProperties.Preset("alpha", "acme/alpha-banner", List.of("acme/alpha-1", "alpha-2")),
                new ShowcaseProperties.Preset("beta", null, List.of("acme/beta-1", "acme/alpha-1"))));
        ShowcaseCatalog real = new ShowcaseCatalog();
        ReflectionTestUtils.setField(real, "properties", properties);
        ReflectionTestUtils.setField(service, "showcaseCatalog", real);

        StepVerifier.withVirtualTime(() -> service.refreshPins())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        InOrder order = inOrder(github);
        order.verify(github).refreshRepository("acme", "alpha-banner");
        order.verify(github).refreshRepository("acme", "alpha-1");
        order.verify(github).refreshRepository(ShowcaseCatalog.DEFAULT_OWNER, "alpha-2");
        order.verify(github).refreshRepository("acme", "beta-1");
        verify(github, times(4)).refreshRepository(anyString(), anyString());
    }
}
