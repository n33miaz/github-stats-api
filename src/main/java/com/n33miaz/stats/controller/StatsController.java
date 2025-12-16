package com.n33miaz.stats.controller;

import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class StatsController {

    @Autowired
    private SvgService svgService;

    @Autowired
    private GithubService githubService;

    @Autowired
    private WakaTimeService wakaTimeService;

    @Autowired
    private com.n33miaz.stats.service.LastFmService lastFmService;

    @Autowired
    private BadgeService badgeService;

    @GetMapping("/test")
    public ResponseEntity<String> getTestSvg(@RequestParam(defaultValue = "Hello n33miaz") String text) {
        String svg = svgService.generateTestSvg(text);
        return createSvgResponse(svg, 0);
    }

    @GetMapping("/pin")
    public Mono<ResponseEntity<String>> getRepoPin(
            @RequestParam String username,
            @RequestParam String repo,
            @RequestParam(required = false) String custom_title,
            @RequestParam(required = false) Integer title_size,
            @RequestParam(defaultValue = "400") int min_width,
            @RequestParam(defaultValue = "800") int max_width,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border,
            @RequestParam(defaultValue = "true") boolean show_description) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        return githubService.fetchRepository(username, repo)
                .map(repository -> {
                    String svg = svgService.generateRepoCard(
                            repository, colors, hide_border, show_description,
                            custom_title, title_size, min_width, max_width);
                    return createSvgResponse(svg, 1800);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Repo...", 400, 120, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    e.printStackTrace();
                    String errorSvg = svgService.generateTestSvg("Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @GetMapping("/layout/pins")
    public Mono<ResponseEntity<String>> getCombinedPins(
            @RequestParam String username,
            @RequestParam String repo1,
            @RequestParam String repo2,
            @RequestParam String repo3,
            @RequestParam(required = false) String custom_title1,
            @RequestParam(required = false) String custom_title2,
            @RequestParam(required = false) String custom_title3,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        // redirect para a URL do repositório
        var fetchRepo = new java.util.function.BiFunction<String, String, Mono<com.n33miaz.stats.service.SvgService.SvgMergeItem>>() {
            @Override
            public Mono<com.n33miaz.stats.service.SvgService.SvgMergeItem> apply(String repoName, String customTitle) {
                String repoUrl = "https://github.com/" + username + "/" + repoName;

                return githubService.fetchRepository(username, repoName)
                        .map(repository -> {
                            String svg = svgService.generateRepoCard(
                                    repository, colors, hide_border, true,
                                    customTitle, 30, 300, 400);
                            return new com.n33miaz.stats.service.SvgService.SvgMergeItem(svg, repoUrl);
                        })
                        .switchIfEmpty(Mono.just(new com.n33miaz.stats.service.SvgService.SvgMergeItem(
                                svgService.generateLoadingCard("Repo not found", 300, 150, colors, hide_border),
                                repoUrl)));
            }
        };

        return Mono.zip(
                fetchRepo.apply(repo1, custom_title1),
                fetchRepo.apply(repo2, custom_title2),
                fetchRepo.apply(repo3, custom_title3)).map(tuple -> {
                    List<com.n33miaz.stats.service.SvgService.SvgMergeItem> items = List.of(tuple.getT1(),
                            tuple.getT2(), tuple.getT3());
                    String merged = svgService.mergeSvgsHorizontal(items, 15);
                    return createSvgResponse(merged, 3600);
                });
    }

    @GetMapping("/banner")
    public ResponseEntity<String> getProjectBanner(
            @RequestParam(defaultValue = "LumiLivre") String title,
            @RequestParam(defaultValue = "Sistema de Gerenciamento Bibliotecário") String subtitle,
            @RequestParam(defaultValue = "Bachelor's Thesis (TCC)") String tag,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String text_color) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (text_color != null)
            colors.put("text_color", text_color);

        String svg = svgService.generateProjectBanner(title, subtitle, tag, colors);
        return createSvgResponse(svg, 86400);
    }

    @GetMapping("/stats")
    public Mono<ResponseEntity<String>> getGithubStats(
            @RequestParam String username,
            @RequestParam(required = false) String waka_user,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        String finalWakaUser = waka_user != null ? waka_user : username;

        return Mono.zip(
                githubService.fetchUserStats(username),
                wakaTimeService.getAllTimeStats(finalWakaUser)
                        .map(res -> (res.data() != null && res.data().text() != null) ? res.data().text() : "")
                        .defaultIfEmpty(""))
                .map(tuple -> {
                    var stats = tuple.getT1();
                    var timeText = tuple.getT2();

                    String svg = svgService.generateStatsCard(stats, colors, hide_border, timeText);
                    return createSvgResponse(svg, 3600);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Stats...", 450, 220, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    e.printStackTrace();
                    String errorSvg = svgService.generateTestSvg("Stats Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @GetMapping("/streak")
    public Mono<ResponseEntity<String>> getStreakStats(
            @RequestParam String username,
            @RequestParam(required = false) String waka_user,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(required = false) String ring,
            @RequestParam(required = false) String fire,
            @RequestParam(required = false) String currStreakNum,
            @RequestParam(required = false) String sideNums,
            @RequestParam(required = false) String sideLabels,
            @RequestParam(required = false) String dates,
            @RequestParam(required = false) String timeCoded,
            @RequestParam(defaultValue = "false") boolean hide_border) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);
        if (ring != null)
            colors.put("ring", ring);
        else if (title_color != null)
            colors.put("ring", title_color);
        if (fire != null)
            colors.put("fire", fire);
        else if (title_color != null)
            colors.put("fire", title_color);
        if (currStreakNum != null)
            colors.put("currStreakNum", currStreakNum);
        else if (text_color != null)
            colors.put("currStreakNum", text_color);
        if (sideNums != null)
            colors.put("sideNums", sideNums);
        else if (text_color != null)
            colors.put("sideNums", text_color);
        if (sideLabels != null)
            colors.put("sideLabels", sideLabels);
        if (dates != null)
            colors.put("dates", dates);

        String finalWakaUser = waka_user != null ? waka_user : username;

        Mono<String> wakaTimeMono;
        if (timeCoded != null && !timeCoded.isEmpty()) {
            wakaTimeMono = Mono.just(timeCoded);
        } else {
            wakaTimeMono = wakaTimeService.getDailySummaries(finalWakaUser, 0)
                    .map(response -> {
                        if (response != null && response.data() != null && !response.data().isEmpty()) {
                            var todayData = response.data().get(response.data().size() - 1);
                            if (todayData.grandTotal() != null) {
                                return todayData.grandTotal().text();
                            }
                        }
                        return "";
                    })
                    .defaultIfEmpty("");
        }

        return Mono.zip(githubService.fetchStreakStats(username), wakaTimeMono)
                .map(tuple -> {
                    var stats = tuple.getT1();
                    var timeText = tuple.getT2();
                    String svg = svgService.generateStreakCard(stats, colors, hide_border, timeText);
                    return createSvgResponse(svg, 3600);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Streak...", 450, 220, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    e.printStackTrace();
                    String errorSvg = svgService.generateTestSvg("Streak Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @GetMapping("/layout/stats")
    public Mono<ResponseEntity<String>> getCombinedStats(
            @RequestParam String username,
            @RequestParam(required = false) String waka_user,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        if (title_color != null) {
            colors.put("ring", title_color);
            colors.put("fire", title_color);
        }
        if (text_color != null) {
            colors.put("currStreakNum", text_color);
            colors.put("sideNums", text_color);
        }

        String finalWakaUser = waka_user != null ? waka_user : username;

        Mono<String> statsMono = Mono.zip(
                githubService.fetchUserStats(username),
                wakaTimeService.getAllTimeStats(finalWakaUser)
                        .map(res -> (res.data() != null && res.data().text() != null) ? res.data().text() : "")
                        .defaultIfEmpty(""))
                .map(tuple -> svgService.generateStatsCard(tuple.getT1(), colors, hide_border, tuple.getT2()));

        Mono<String> streakMono = Mono.zip(
                githubService.fetchStreakStats(username),
                wakaTimeService.getDailySummaries(finalWakaUser, 0)
                        .map(response -> {
                            if (response != null && response.data() != null && !response.data().isEmpty()) {
                                var todayData = response.data().get(response.data().size() - 1);
                                if (todayData.grandTotal() != null)
                                    return todayData.grandTotal().text();
                            }
                            return "";
                        }).defaultIfEmpty(""))
                .map(tuple -> svgService.generateStreakCard(tuple.getT1(), colors, hide_border, tuple.getT2()));

        return Mono.zip(statsMono, streakMono)
                .map(tuple -> {
                    List<com.n33miaz.stats.service.SvgService.SvgMergeItem> items = List.of(
                            new com.n33miaz.stats.service.SvgService.SvgMergeItem(tuple.getT1(), null),
                            new com.n33miaz.stats.service.SvgService.SvgMergeItem(tuple.getT2(), null));
                    String merged = svgService.mergeSvgsHorizontal(items, 20);
                    return createSvgResponse(merged, 3600);
                })
                .onErrorResume(e -> {
                    e.printStackTrace();
                    return Mono.just(new ResponseEntity<>(svgService.generateTestSvg("Error: " + e.getMessage()),
                            HttpStatus.BAD_REQUEST));
                });
    }

    @GetMapping("/badge")
    public Mono<ResponseEntity<String>> getSingleBadge(
            @RequestParam String icon,
            @RequestParam(required = false) String label,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(required = false) String text_color) {

        Map<String, String> colors = new HashMap<>();
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);
        if (text_color != null)
            colors.put("text_color", text_color);

        String finalLabel = (label != null) ? label : icon.substring(0, 1).toUpperCase() + icon.substring(1);

        return badgeService.getIconBase64(icon)
                .defaultIfEmpty("")
                .map(base64 -> {
                    String svg = svgService.generateStandaloneBadge(finalLabel, base64, colors);
                    return createSvgResponse(svg, 86400);
                });
    }

    @GetMapping("/layout/badges")
    public Mono<ResponseEntity<String>> getBadgesLayout(
            @RequestParam String icons,
            @RequestParam(required = false) String labels,
            @RequestParam(defaultValue = "800") int width,
            @RequestParam(defaultValue = "10") int gap,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(required = false) String text_color) {

        Map<String, String> colors = new HashMap<>();
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);
        if (text_color != null)
            colors.put("text_color", text_color);

        String[] iconList = icons.split(",");
        String[] labelList = (labels != null) ? labels.split(",") : iconList;

        List<Mono<com.n33miaz.stats.service.SvgService.BadgeItem>> monos = new ArrayList<>();

        for (int i = 0; i < iconList.length; i++) {
            String icon = iconList[i].trim();
            String label = (i < labelList.length) ? labelList[i].trim() : icon;

            if (labels == null) {
                label = label.substring(0, 1).toUpperCase() + label.substring(1);
            }

            String finalLabel = label;
            monos.add(badgeService.getIconBase64(icon)
                    .map(base64 -> new com.n33miaz.stats.service.SvgService.BadgeItem(finalLabel, base64))
                    .defaultIfEmpty(new com.n33miaz.stats.service.SvgService.BadgeItem(finalLabel, "")));
        }

        return Mono.zip(monos, results -> {
            List<com.n33miaz.stats.service.SvgService.BadgeItem> items = new ArrayList<>();
            for (Object o : results) {
                items.add((com.n33miaz.stats.service.SvgService.BadgeItem) o);
            }
            return items;
        }).map(items -> {
            String svg = svgService.generateBadgesGrid(items, width, gap, colors, false);
            return createSvgResponse(svg, 86400);
        });
    }

    @GetMapping("/langs")
    public Mono<ResponseEntity<String>> getLanguagesCard(
            @RequestParam String username,
            @RequestParam(required = false) String waka_user,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {

        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        String finalWakaUser = waka_user != null ? waka_user : username;

        return Mono.zip(
                githubService.fetchTopLanguages(username),
                wakaTimeService.getWeeklyStats(finalWakaUser)
                        .map(response -> response.data())
                        .defaultIfEmpty(new com.n33miaz.stats.dto.WakaTimeStatsResponse.Data(
                                Collections.emptyList(), Collections.emptyList(), null)))
                .map(tuple -> {
                    var ghLangs = tuple.getT1();
                    var wakaData = tuple.getT2();
                    String svg = svgService.generateLanguageCard(ghLangs, wakaData, colors, hide_border);
                    return createSvgResponse(svg, 3600 * 24);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Langs...", 800, 215, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    e.printStackTrace();
                    String errorSvg = svgService.generateTestSvg("Lang Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @GetMapping("/graph")
    public Mono<ResponseEntity<String>> getContributionGraph(
            @RequestParam String username,
            @RequestParam(required = false) String waka_user,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {
        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        String finalWakaUser = waka_user != null ? waka_user : username;

        return Mono.zip(
                githubService.fetchContributions(username),
                wakaTimeService.getDailySummaries(finalWakaUser, 7)
                        .defaultIfEmpty(new com.n33miaz.stats.dto.WakaTimeSummaryResponse(Collections.emptyList())))
                .map(tuple -> {
                    var githubData = tuple.getT1();
                    var wakaData = tuple.getT2();
                    String svg = svgService.generateContributionGraph(githubData, wakaData, colors, hide_border,
                            username);
                    return createSvgResponse(svg, 3600);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Graph...", 800, 300, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }));
    }

    @GetMapping("/music")
    public Mono<ResponseEntity<String>> getMusicCard(
            @RequestParam String user,
            @RequestParam(required = false, defaultValue = "7day") String period,
            @RequestParam(required = false) String title_color,
            @RequestParam(required = false) String icon_color,
            @RequestParam(required = false) String text_color,
            @RequestParam(required = false) String bg_color,
            @RequestParam(required = false) String border_color,
            @RequestParam(defaultValue = "false") boolean hide_border) {
        Map<String, String> colors = new HashMap<>();
        if (title_color != null)
            colors.put("title_color", title_color);
        if (icon_color != null)
            colors.put("icon_color", icon_color);
        if (text_color != null)
            colors.put("text_color", text_color);
        if (bg_color != null)
            colors.put("bg_color", bg_color);
        if (border_color != null)
            colors.put("border_color", border_color);

        String periodText = switch (period) {
            case "overall" -> "All Time";
            case "7day" -> "7 Days";
            case "1month" -> "1 Month";
            case "3month" -> "3 Months";
            case "12month" -> "1 Year";
            default -> "7 Days";
        };

        return lastFmService.getDashboardData(user, period)
                .map(data -> {
                    String svg = svgService.generateMusicDashboard(data, colors, hide_border, periodText);
                    return createSvgResponse(svg, 60);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Music...", 800, 215, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    e.printStackTrace();
                    String errorSvg = svgService.generateTestSvg("Music Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    private ResponseEntity<String> createSvgResponse(String svg, int cacheAge) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "image/svg+xml");
        if (cacheAge > 0) {
            headers.add("Cache-Control", "public, max-age=" + cacheAge);
        } else {
            headers.add("Cache-Control", "no-cache");
        }
        return new ResponseEntity<>(svg, headers, HttpStatus.OK);
    }
}