package com.n33miaz.stats.service;

import com.n33miaz.stats.limit.AllowedUsers;
import com.n33miaz.stats.limit.UpstreamBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

        private static final Logger log = LoggerFactory.getLogger(CacheMaintenanceService.class);

        @Autowired
        private GithubService githubService;

        @Autowired
        private WakaTimeService wakaTimeService;

        @Autowired
        private MusicService musicService;

        @Autowired
        private AllowedUsers allowedUsers;

        @Autowired
        private ShowcaseCatalog showcaseCatalog;

        @EventListener(ApplicationReadyEvent.class)
        public void onStartup() {
                log.info(
                                "--- [Startup] Iniciando aquecimento inicial de cache (com delay) ---");

                Mono.delay(Duration.ofSeconds(5))
                                .then(Mono.defer(() -> executeRefreshChain()))
                                .subscribe();
        }

        @Scheduled(cron = "0 0 */4 * * *", zone = "America/Sao_Paulo")
        public void scheduledRefresh() {
                log.info("--- [Maintenance] Iniciando atualização agendada: {} ---", LocalDateTime.now());
                executeRefreshChain().subscribe();
        }

        Mono<Void> refreshPins() {
                List<ShowcaseCatalog.RepoRef> repositories = showcaseCatalog.warmupRepositories();
                if (repositories.isEmpty()) {
                        log.info("- [Maintenance] No showcase repositories configured; skipping pin refresh");
                        return Mono.empty();
                }
                return Flux.range(0, repositories.size())
                                .concatMap(i -> {
                                        ShowcaseCatalog.RepoRef repo = repositories.get(i);
                                        Duration pause = Duration.ofSeconds(i == repositories.size() - 1 ? 2 : 1);
                                        return githubService.refreshRepository(repo.owner(), repo.name())
                                                        .doOnSuccess(v -> log
                                                                        .info("✓ Pin {} atualizado", repo.name()))
                                                        .then(Mono.delay(pause));
                                })
                                .then();
        }

        /** Refreshes the owner's cards; runs outside any request, so no usage limit applies. */
        Mono<Void> executeRefreshChain() {
                String owner = allowedUsers.owner();
                String wakaOwner = allowedUsers.owner(UpstreamBudget.Provider.WAKATIME);
                return Mono.empty()
                                // ==========================================
                                // GITHUB
                                // ==========================================
                                .then(githubService.refreshUserStats(owner)
                                                .doOnSuccess(v -> log.info("✓ Stats Github atualizados")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshStreakStats(owner)
                                                .doOnSuccess(v -> log.info("✓ Streak Github atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshTopLanguages(owner)
                                                .doOnSuccess(v -> log.info("✓ Top Langs Github atualizadas")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(githubService.refreshContributions(owner)
                                                .doOnSuccess(v -> log
                                                                .info("✓ Contributions Graph atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                // Atualiza os Pins
                                .then(Mono.defer(this::refreshPins))

                                // ==========================================
                                // WAKATIME
                                // ==========================================
                                .then(wakaTimeService.refreshAllTimeStats(wakaOwner)
                                                .doOnSuccess(v -> log.info("✓ Stats WakaTime atualizados")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshDailySummaries(wakaOwner, 0)
                                                .doOnSuccess(v -> log
                                                                .info("✓ WakaTime Daily (Streak) atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshDailySummaries(wakaOwner, 7)
                                                .doOnSuccess(v -> log
                                                                .info("✓ WakaTime 7 Days (Graph) atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(1)))

                                .then(wakaTimeService.refreshWeeklyStats(wakaOwner)
                                                .doOnSuccess(v -> log.info("✓ Weekly WakaTime atualizado")))
                                .then(Mono.delay(Duration.ofSeconds(2)))

                                // ==========================================
                                // MÚSICA (ListenBrainz ou Last.fm)
                                // ==========================================
                                .then(musicService.refreshDashboardData(owner, "7day")
                                                .doOnSuccess(v -> log.info("✓ Music Dashboard atualizado")))

                                // ==========================================
                                // FINALIZAÇÃO
                                // ==========================================
                                .doOnSuccess(v -> log.info(
                                                "--- [Maintenance] Ciclo de atualização finalizado com sucesso. ---"))
                                .doOnError(error -> log
                                                .error("--- [Maintenance] Erro crítico durante atualização: {} ---",
                                                                error.getMessage()))
                                .then();
        }
}