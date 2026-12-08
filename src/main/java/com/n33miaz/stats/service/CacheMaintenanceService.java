package com.n33miaz.stats.service;

import org.springframework.beans.factory.annotation.Autowired;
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
        private MusicService musicService;

        private static final String MY_USER = "n33miaz";

        @Autowired
        private ShowcaseCatalog showcaseCatalog;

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
                List<ShowcaseCatalog.RepoRef> repositories = showcaseCatalog.warmupRepositories();
                if (repositories.isEmpty()) {
                        System.out.println("- [Maintenance] No showcase repositories configured; skipping pin refresh");
                        return Mono.empty();
                }
                return Flux.range(0, repositories.size())
                                .concatMap(i -> {
                                        ShowcaseCatalog.RepoRef repo = repositories.get(i);
                                        Duration pause = Duration.ofSeconds(i == repositories.size() - 1 ? 2 : 1);
                                        return githubService.refreshRepository(repo.owner(), repo.name())
                                                        .doOnSuccess(v -> System.out
                                                                        .println("✓ Pin " + repo.name() + " atualizado"))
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
                                // MÚSICA (ListenBrainz ou Last.fm)
                                // ==========================================
                                .then(musicService.refreshDashboardData(MY_USER, "7day")
                                                .doOnSuccess(v -> System.out.println("✓ Music Dashboard atualizado")))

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