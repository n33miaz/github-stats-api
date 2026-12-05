package com.n33miaz.stats.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class CacheMaintenanceServiceTest {

    private GithubService github;
    private WakaTimeService waka;
    private LastFmService lastFm;
    private CacheMaintenanceService service;

    @BeforeEach
    void setUp() {
        github = mock(GithubService.class);
        waka = mock(WakaTimeService.class);
        lastFm = mock(LastFmService.class);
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
        ReflectionTestUtils.setField(service, "lastFmService", lastFm);
    }

    @Test
    void emptyListSkipsPinsAndKeepsOtherSteps() {
        ReflectionTestUtils.setField(service, "warmupRepositories", List.of());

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
        ReflectionTestUtils.setField(service, "warmupRepositories", List.of("repo-a", "repo-b"));

        StepVerifier.withVirtualTime(() -> service.refreshPins())
                .expectSubscription()
                .expectNoEvent(Duration.ofMillis(900))
                .thenAwait(Duration.ofMillis(100))
                .expectNoEvent(Duration.ofMillis(1900))
                .thenAwait(Duration.ofMillis(100))
                .verifyComplete();

        InOrder order = inOrder(github);
        order.verify(github).refreshRepository(any(), eq("repo-a"));
        order.verify(github).refreshRepository(any(), eq("repo-b"));
    }

    @Test
    void filledListStillRunsOtherSteps() {
        ReflectionTestUtils.setField(service, "warmupRepositories", List.of("repo-a"));

        StepVerifier.withVirtualTime(() -> service.executeRefreshChain())
                .thenAwait(Duration.ofMinutes(1))
                .verifyComplete();

        verify(github).refreshRepository(any(), eq("repo-a"));
        verify(lastFm).refreshDashboardData(anyString(), eq("7day"));
    }
}
