package com.n33miaz.stats.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class CacheMaintenanceService {

        @Autowired
        private GithubService githubService;

        @Autowired
        private WakaTimeService wakaTimeService;

        @Autowired
        private LastFmService lastFmService;

        private static final String MY_USER = "n33miaz";

        @Value("${cache.warmup.repositories:}")
        private List<String> warmupRepositories = List.of();

        @EventListener(ApplicationReadyEvent.class)
        public void onStartup() {
                System.out.println(
                                "--- [Startup] Iniciando aquecimento inicial de cache (com delay) ---");

                Mono.delay(Duration.ofSeconds(5))
                                .then(Mono.defer(() -> executeRefreshChain()))
                                .subscribe();
        }

        @Scheduled(cron = "0 0 */4 * * *", zone = "America/Sao_Paulo")
        public void scheduledRefresh() {
                System.out.println("--- [Maintenance] Iniciando atualização agendada: " + LocalDateTime.now() + " ---");
                executeRefreshChain().subscribe();
        }

        Mono<Void> refreshPins() {
                List<String> repositories = warmupRepositories == null ? List.<String>of()
                                : warmupRepositories.stream()
                                                .filter(r -> r != null && !r.isBlank())
                                                .map(String::trim)
                                                .toList();
                if (repositories.isEmpty()) {
                        System.out.println("- [Maintenance] No warm-up repositories configured; skipping pin refresh");
                        return Mono.empty();
                }
                return Flux.range(0, repositories.size())
                                .concatMap(i -> {
                                        String repo = repositories.get(i);
                                        Duration pause = Duration.ofSeconds(i == repositories.size() - 1 ? 2 : 1);
                                        return githubService.refreshRepository(MY_USER, repo)
                                                        .doOnSuccess(v -> System.out
                                                                        .println("✓ Pin " + repo + " atualizado"))
                                                        .then(Mono.delay(pause));
                                })
                                .then();
        }

        Mono<Void> executeRefreshChain() {
                return Mono.empty()
                                // ==========================================
                                // GITHUB
                                // ==========================================
                                .then(githubService.refreshUserStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Stats Github atualizados")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshStreakStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Streak Github atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshTopLanguages(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Top Langs Github atualizadas")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshContributions(MY_USER)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ Contributions Graph atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                // Atualiza os Pins
                                .then(Mono.defer(this::refreshPins))

                                // ==========================================
                                // WAKATIME
                                // ==========================================
                                .then(wakaTimeService.refreshAllTimeStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Stats WakaTime atualizados")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshDailySummaries(MY_USER, 0)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ WakaTime Daily (Streak) atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshDailySummaries(MY_USER, 7)
                                                .doOnSuccess(v -> System.out
                                                                .println("✓ WakaTime 7 Days (Graph) atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshWeeklyStats(MY_USER)
                                                .doOnSuccess(v -> System.out.println("✓ Weekly WakaTime atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(2)))

                                // ==========================================
                                // LAST.FM
                                // ==========================================
                                .then(lastFmService.refreshDashboardData(MY_USER, "7day")
                                                .doOnSuccess(v -> System.out.println("✓ LastFM Dashboard atualizado")))

                                // ==========================================
                                // FINALIZAÇÃO
                                // ==========================================
                                .doOnSuccess(v -> System.out.println(
                                                "--- [Maintenance] Ciclo de atualização finalizado com sucesso. ---"))
                                .doOnError(error -> System.err
                                                .println("--- [Maintenance] Erro crítico durante atualização: "
                                                                + error.getMessage() + " ---"))
                                .then();
        }
}