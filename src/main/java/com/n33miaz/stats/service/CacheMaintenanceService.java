package com.n33miaz.stats.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@Service
public class CacheMaintenanceService {

        @Autowired
        private GithubService githubService;

        @Autowired
        private WakaTimeService wakaTimeService;

        @Autowired
        private LastFmService lastFmService;

        private static final String MY_USER = "n33miaz";

        @EventListener(ApplicationReadyEvent.class)
        public void onStartup() {
                System.out.println("--- [Startup] Iniciando aquecimento inicial de cache ---");
                refreshData();
        }

        @Scheduled(cron = "0 0 */4 * * *", zone = "America/Sao_Paulo")
        public void scheduledRefresh() {
                System.out.println("--- [Maintenance] Iniciando atualização agendada: " + LocalDateTime.now() + " ---");
                refreshData();
        }

        public void refreshData() {
                Mono.when(
                                // --- GITHUB ---
                                githubService.refreshUserStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Stats Github atualizados")),

                                githubService.refreshStreakStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Streak Github atualizado")),

                                githubService.refreshTopLanguages(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Top Langs Github atualizadas")),

                                githubService.refreshContributions(MY_USER)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ Contributions Graph atualizado")),

                                // Atualiza os Pins
                                githubService.refreshRepository(MY_USER, "lumilivre-web"),
                                githubService.refreshRepository(MY_USER, "lumilivre-app"),
                                githubService.refreshRepository(MY_USER, "lumilivre-api"),

                                // --- WAKATIME ---
                                wakaTimeService.refreshAllTimeStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Stats WakaTime atualizados")),

                                wakaTimeService.refreshDailySummaries(MY_USER, 0)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ WakaTime Daily (Streak) atualizado")),

                                wakaTimeService.refreshDailySummaries(MY_USER, 7)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ WakaTime 7 Days (Graph) atualizado")),

                                wakaTimeService.refreshWeeklyStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Weekly WakaTime atualizado")),

                                // --- LAST.FM ---
                                lastFmService.refreshDashboardData(MY_USER, "7day")
                                                .doOnSuccess(v -> System.out.println("✓ LastFM Dashboard atualizado"))

                ).subscribe(
                                null,
                                error -> System.err.println("--- [Maintenance] Erro durante atualização: "
                                                + error.getMessage() + " ---"),
                                () -> System.out.println("--- [Maintenance] Ciclo de atualização finalizado. ---"));
        }
}