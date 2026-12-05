package com.n33miaz.stats.controller;

import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WeeklyFocus;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.LastFmService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.theme.Themes;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api")
@Tag(name = "Stats Generator", description = "Endpoints para geração de SVGs dinâmicos")
public class StatsController {

    static final String DEFAULT_BANNER_TITLE = "Project Title";
    static final String DEFAULT_BANNER_SUBTITLE = "Project subtitle";
    static final String DEFAULT_BANNER_TAG = "Project";
    static final String DEFAULT_BANNER_LINK = "https://github.com/TCC-DS-2025";

    @Autowired
    private SvgService svgService;

    @Autowired
    private GithubService githubService;

    @Autowired
    private WakaTimeService wakaTimeService;

    @Autowired
    private LastFmService lastFmService;

    @Autowired
    private BadgeService badgeService;

    @Autowired
    private ShowcaseCatalog showcaseCatalog;

    @Autowired
    private TypingService typingService;

    @Autowired
    private CardCacheProperties cardCache = new CardCacheProperties();

    @Operation(summary = "Teste de SVG", description = "Gera um SVG simples para testar se a API está respondendo.")
    @GetMapping("/test")
    public ResponseEntity<String> getTestSvg(
            @Parameter(description = "Texto a ser exibido no SVG") @RequestParam(defaultValue = "Hello n33miaz") String text) {
        String svg = svgService.generateTestSvg(text);
        return createUncachedSvgResponse(svg);
    }

    @Operation(summary = "Card de Repositório (Pin)", description = "Gera um card estilo 'Pin' para um repositório específico.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/pin")
    public Mono<ResponseEntity<String>> getRepoPin(
            @Parameter(description = "Usuário dono do repositório", example = "n33miaz") @RequestParam String username,
            @Parameter(description = "Nome do repositório", example = "github-stats-api") @RequestParam String repo,
            @Parameter(description = "Título customizado (opcional)") @RequestParam(required = false) String custom_title,
            @Parameter(description = "Tamanho da fonte do título") @RequestParam(required = false) Integer title_size,
            @Parameter(description = "Largura mínima") @RequestParam(defaultValue = "400") int min_width,
            @Parameter(description = "Largura máxima") @RequestParam(defaultValue = "800") int max_width,
            @Parameter(description = "Cor do título (hex)") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones (hex)") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto (hex)") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo (hex)") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda (hex)") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Mostrar descrição") @RequestParam(defaultValue = "true") boolean show_description,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    return createSvgResponse(svg, CardCacheProperties.OTHERS);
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

    @Operation(summary = "Layout de Pins Combinados", description = "Gera uma imagem única contendo 3 cards de repositórios lado a lado.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/layout/pins")
    public Mono<ResponseEntity<String>> getCombinedPins(
            @Parameter(description = "Usuário dono dos repositórios") @RequestParam String username,
            @Parameter(description = "Nome do repositório 1") @RequestParam String repo1,
            @Parameter(description = "Nome do repositório 2") @RequestParam String repo2,
            @Parameter(description = "Nome do repositório 3") @RequestParam String repo3,
            @Parameter(description = "Título customizado repo 1") @RequestParam(required = false) String custom_title1,
            @Parameter(description = "Título customizado repo 2") @RequestParam(required = false) String custom_title2,
            @Parameter(description = "Título customizado repo 3") @RequestParam(required = false) String custom_title3,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    return createSvgResponse(merged, CardCacheProperties.OTHERS);
                });
    }

    @Operation(summary = "Showcase do Projeto", description = "Gera uma imagem única com o banner do projeto e os pins configurados em uma única linha.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @ApiResponse(responseCode = "404", description = "Preset desconhecido")
    @GetMapping("/layout/showcase")
    public Mono<ResponseEntity<String>> getShowcase(
            @Parameter(description = "Nome do preset (padrão: preset padrão configurado)") @RequestParam(required = false) String project,
            @Parameter(description = "Layout (apenas 'row')") @RequestParam(defaultValue = "row") String layout,
            @Parameter(description = "Largura máxima da linha em pixels") @RequestParam(defaultValue = "1200") int width,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        if (!"row".equalsIgnoreCase(layout)) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        var showcase = showcaseCatalog.find(project);
        if (showcase.isEmpty()) {
            return Mono.just(ResponseEntity.notFound().build());
        }

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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

        int maxWidth = Math.max(200, Math.min(width, 4000));
        var preset = showcase.get();
        AtomicBoolean degraded = new AtomicBoolean();

        Mono<SvgService.SvgMergeItem> banner = showcaseBanner(preset.banner(), colors, degraded);
        Mono<List<SvgService.SvgMergeItem>> pins = Flux.fromIterable(preset.pins())
                .concatMap(repo -> showcasePin(repo, colors, hide_border, degraded))
                .collectList();

        return Mono.zip(banner, pins).map(tuple -> {
            List<SvgService.SvgMergeItem> items = new ArrayList<>();
            items.add(tuple.getT1());
            items.addAll(tuple.getT2());
            String svg = svgService.mergeSvgsRowScaled(items, 15, maxWidth);
            return degraded.get() ? createSvgResponse(svg, 5) : createSvgResponse(svg, CardCacheProperties.OTHERS);
        });
    }

    private Mono<SvgService.SvgMergeItem> showcaseBanner(ShowcaseCatalog.RepoRef repo, Map<String, String> colors,
            AtomicBoolean degraded) {
        if (repo == null) {
            return Mono.just(new SvgService.SvgMergeItem(
                    svgService.generateProjectBanner(DEFAULT_BANNER_TITLE, DEFAULT_BANNER_SUBTITLE,
                            DEFAULT_BANNER_TAG, colors, DEFAULT_BANNER_LINK),
                    DEFAULT_BANNER_LINK));
        }
        String url = "https://github.com/" + repo.owner() + "/" + repo.name();
        return githubService.fetchRepository(repo.owner(), repo.name())
                .map(r -> new SvgService.SvgMergeItem(
                        svgService.generateProjectBanner(
                                r.name(),
                                r.description() == null || r.description().isBlank() ? DEFAULT_BANNER_SUBTITLE
                                        : r.description(),
                                r.primaryLanguage() == null ? DEFAULT_BANNER_TAG : r.primaryLanguage().name(),
                                colors, url),
                        url))
                .switchIfEmpty(Mono.fromSupplier(() -> plainBanner(repo, url, colors, degraded)))
                .onErrorResume(e -> Mono.fromSupplier(() -> plainBanner(repo, url, colors, degraded)));
    }

    private SvgService.SvgMergeItem plainBanner(ShowcaseCatalog.RepoRef repo, String url, Map<String, String> colors,
            AtomicBoolean degraded) {
        degraded.set(true);
        return new SvgService.SvgMergeItem(
                svgService.generateProjectBanner(repo.name(), DEFAULT_BANNER_SUBTITLE, DEFAULT_BANNER_TAG, colors,
                        url),
                url);
    }

    private Mono<SvgService.SvgMergeItem> showcasePin(ShowcaseCatalog.RepoRef repo, Map<String, String> colors,
            boolean hideBorder, AtomicBoolean degraded) {
        String url = "https://github.com/" + repo.owner() + "/" + repo.name();
        return githubService.fetchRepository(repo.owner(), repo.name())
                .map(r -> new SvgService.SvgMergeItem(
                        svgService.generateRepoCard(r, colors, hideBorder, true, null, 30, 300, 400), url))
                .switchIfEmpty(Mono.fromSupplier(() -> notFoundPin(url, colors, hideBorder, degraded)))
                .onErrorResume(e -> Mono.fromSupplier(() -> notFoundPin(url, colors, hideBorder, degraded)));
    }

    private SvgService.SvgMergeItem notFoundPin(String url, Map<String, String> colors, boolean hideBorder,
            AtomicBoolean degraded) {
        degraded.set(true);
        return new SvgService.SvgMergeItem(
                svgService.generateLoadingCard("Repo not found", 300, 150, colors, hideBorder), url);
    }

    @Operation(summary = "Banner do Projeto", description = "Gera um banner largo com título, subtítulo e tag.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/banner")
    public ResponseEntity<String> getProjectBanner(
            @Parameter(description = "Título principal") @RequestParam(defaultValue = DEFAULT_BANNER_TITLE) String title,
            @Parameter(description = "Subtítulo") @RequestParam(defaultValue = DEFAULT_BANNER_SUBTITLE) String subtitle,
            @Parameter(description = "Tag pequena (ex: TCC)") @RequestParam(defaultValue = DEFAULT_BANNER_TAG) String tag,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
        if (title_color != null)
            colors.put("title_color", title_color);
        if (text_color != null)
            colors.put("text_color", text_color);

        String linkUrl = DEFAULT_BANNER_LINK;

        String svg = svgService.generateProjectBanner(title, subtitle, tag, colors, linkUrl);
        return createSvgResponse(svg, CardCacheProperties.OTHERS);
    }

    @Operation(summary = "Typing text", description = "Animated SVG (SMIL, no script) that types and deletes each line in turn. "
            + "Parameters: lines = lines separated by ';' (default \"Hello\", at most 10 lines, each cut at 100 characters); "
            + "color = hex text color with or without '#' (default 2f80ed); "
            + "size = font size in px (8-64, default 20); "
            + "width = image width in px (100-1200, default 500). Text is XML-escaped.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/typing")
    public ResponseEntity<String> getTyping(
            @Parameter(description = "Lines separated by ';' (max 10 lines, 100 characters each)", example = "Hello;World") @RequestParam(defaultValue = TypingService.DEFAULT_LINE) String lines,
            @Parameter(description = "Text color (hex)", example = "2f80ed") @RequestParam(required = false) String color,
            @Parameter(description = "Font size in px (8-64)", example = "20") @RequestParam(required = false) Integer size,
            @Parameter(description = "Image width in px (100-1200)", example = "500") @RequestParam(required = false) Integer width) {
        return createSvgResponse(typingService.generateTyping(lines, color, size, width), CardCacheProperties.OTHERS);
    }

    @Operation(summary = "Estatísticas Gerais", description = "Card com total de commits, PRs, Issues, Contribuições e Rank (GitHub + WakaTime).")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/stats")
    public Mono<ResponseEntity<String>> getGithubStats(
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime (opcional, usa o mesmo do GitHub se omitido)") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    return createSvgResponse(svg, CardCacheProperties.STATS);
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

    @Operation(summary = "Streak Stats", description = "Card com sequência de dias codando (Streak) e total de commits do ano.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/streak")
    public Mono<ResponseEntity<String>> getStreakStats(
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Cor do anel de progresso") @RequestParam(required = false) String ring,
            @Parameter(description = "Cor do ícone de fogo") @RequestParam(required = false) String fire,
            @Parameter(description = "Cor do número do streak atual") @RequestParam(required = false) String currStreakNum,
            @Parameter(description = "Cor dos números laterais") @RequestParam(required = false) String sideNums,
            @Parameter(description = "Cor dos labels laterais") @RequestParam(required = false) String sideLabels,
            @Parameter(description = "Cor das datas") @RequestParam(required = false) String dates,
            @Parameter(description = "Tempo codado (override manual)") @RequestParam(required = false) String timeCoded,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    return createSvgResponse(svg, CardCacheProperties.STATS);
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

    @Operation(summary = "Layout Stats + Streak", description = "Combina o card de Stats e o card de Streak em uma única imagem horizontal.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/layout/stats")
    public Mono<ResponseEntity<String>> getCombinedStats(
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    String merged = svgService.mergeSvgsHorizontal(items, 5);
                    return createSvgResponse(merged, CardCacheProperties.STATS);
                })
                .onErrorResume(e -> {
                    e.printStackTrace();
                    return Mono.just(new ResponseEntity<>(svgService.generateTestSvg("Error: " + e.getMessage()),
                            HttpStatus.BAD_REQUEST));
                });
    }

    @Operation(summary = "Badge Único", description = "Gera um badge (escudo) com ícone e texto.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/badge")
    public Mono<ResponseEntity<String>> getSingleBadge(
            @Parameter(description = "Nome do ícone (ex: java, docker, gmail)") @RequestParam String icon,
            @Parameter(description = "Texto do badge (opcional)") @RequestParam(required = false) String label,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Link ao clicar (opcional)") @RequestParam(required = false) String link,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
                    String svg = svgService.generateStandaloneBadge(finalLabel, base64, colors, link);
                    return createSvgResponse(svg, CardCacheProperties.BADGES);
                });
    }

    @Operation(summary = "Layout de Badges (Grid)", description = "Gera uma grade de badges para tecnologias ou ferramentas.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/layout/badges")
    public Mono<ResponseEntity<String>> getBadgesLayout(
            @Parameter(description = "Lista de ícones separados por vírgula") @RequestParam String icons,
            @Parameter(description = "Lista de labels separados por vírgula (opcional)") @RequestParam(required = false) String labels,
            @Parameter(description = "Largura total da imagem") @RequestParam(defaultValue = "800") int width,
            @Parameter(description = "Espaço entre badges") @RequestParam(defaultValue = "10") int gap,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
            return createSvgResponse(svg, CardCacheProperties.BADGES);
        });
    }

    @Operation(summary = "Top Linguagens", description = "Gráfico de rosca mostrando linguagens mais usadas.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/langs")
    public Mono<ResponseEntity<String>> getLanguagesCard(
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Weekly focus mode: time, code, grouped or hybrid") @RequestParam(defaultValue = "grouped") String focus,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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

        WeeklyFocus.Mode focusMode = WeeklyFocus.Mode.parse(focus);
        String finalWakaUser = waka_user != null ? waka_user : username;

        String linkUrl = "https://wakatime.com/@" + finalWakaUser;

        return Mono.zip(
                githubService.fetchTopLanguages(username),
                wakaTimeService.getWeeklyStats(finalWakaUser)
                        .map(response -> response.data())
                        .defaultIfEmpty(new com.n33miaz.stats.dto.WakaTimeStatsResponse.Data(Collections.emptyList(),
                                Collections.emptyList(), null)))
                .map(tuple -> {
                    var ghLangs = tuple.getT1();
                    var wakaData = tuple.getT2();
                    String svg = svgService.generateLanguageCard(ghLangs, wakaData, colors, hide_border, linkUrl, focusMode);
                    return createSvgResponse(svg, CardCacheProperties.STATS);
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

    @Operation(summary = "Gráfico de Contribuição", description = "Gráfico de área mostrando commits e tempo de código nos últimos 7 dias.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/graph")
    public Mono<ResponseEntity<String>> getContributionGraph(
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Janela em dias: 7, 30 ou 90 (outro valor usa 7)") @RequestParam(required = false) String days,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {
        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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
        int window = resolveGraphDays(days);

        return Mono.zip(
                githubService.fetchContributions(username),
                wakaTimeService.getDailySummaries(finalWakaUser, window)
                        .defaultIfEmpty(new com.n33miaz.stats.dto.WakaTimeSummaryResponse(Collections.emptyList())))
                .map(tuple -> {
                    var githubData = tuple.getT1();
                    var wakaData = tuple.getT2();
                    String svg = svgService.generateContributionGraph(githubData, wakaData, colors, hide_border,
                            username, window);
                    return createSvgResponse(svg, CardCacheProperties.STATS);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Graph...", 800, 300, colors,
                            hide_border);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }));
    }

    static int resolveGraphDays(String raw) {
        if (raw != null) {
            String v = raw.trim();
            if (v.equals("30"))
                return 30;
            if (v.equals("90"))
                return 90;
        }
        return 7;
    }

    @Operation(summary = "Dashboard de Música (LastFM)", description = "Mostra a música tocando agora e top artistas.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/music")
    public Mono<ResponseEntity<String>> getMusicCard(
            @Parameter(description = "Usuário LastFM") @RequestParam String user,
            @Parameter(description = "Período") @RequestParam(required = false, defaultValue = "7day") String period,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Ocultar borda") @RequestParam(defaultValue = "false") boolean hide_border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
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

        String linkUrl = "https://www.last.fm/user/" + user;

        return lastFmService.getDashboardData(user, period)
                .map(data -> {
                    String svg = svgService.generateMusicDashboard(data, colors, hide_border, periodText, linkUrl);
                    return createSvgResponse(svg, CardCacheProperties.MUSIC);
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

    private ResponseEntity<String> createSvgResponse(String svg, String cardType) {
        return createSvgResponse(svg, cardCache.maxAgeFor(cardType));
    }

    private ResponseEntity<String> createSvgResponse(String svg, int cacheAge) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "image/svg+xml");
        headers.add("Cache-Control", "public, max-age=" + Math.max(cacheAge, 0));
        return new ResponseEntity<>(svg, headers, HttpStatus.OK);
    }

    private ResponseEntity<String> createUncachedSvgResponse(String svg) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "image/svg+xml");
        headers.add("Cache-Control", "no-cache");
        return new ResponseEntity<>(svg, headers, HttpStatus.OK);
    }
}
