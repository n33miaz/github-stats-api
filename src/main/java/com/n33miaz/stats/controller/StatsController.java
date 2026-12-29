package com.n33miaz.stats.controller;

import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.service.BadgeService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.TypingService;
import com.n33miaz.stats.service.WeeklyFocus;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.WakaTimeService.Timed;
import com.n33miaz.stats.service.MusicService;
import com.n33miaz.stats.service.ShowcaseCatalog;
import com.n33miaz.stats.theme.BannerTheme;
import com.n33miaz.stats.theme.ElementColors;
import com.n33miaz.stats.theme.Themes;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api")
@Tag(name = "Stats Generator", description = "Endpoints para geração de SVGs dinâmicos")
public class StatsController {

    private static final Logger log = LoggerFactory.getLogger(StatsController.class);

    static final String DEFAULT_BANNER_TITLE = "Project Title";
    static final String DEFAULT_BANNER_SUBTITLE = "Project subtitle";
    static final String DEFAULT_BANNER_TAG = "Project";

    private static final Pattern SAFE_LINK = Pattern.compile("^(https?://|mailto:)", Pattern.CASE_INSENSITIVE);
    private static final Set<String> TIME_ZONES = ZoneId.getAvailableZoneIds();
    static final String BORDER_DESCRIPTION = "Draw the border: true or false (default: a given border_color turns it on, else stats.border.default, false)";

    private static final String TIME_ZONE_DESCRIPTION = "IANA time zone for local dates (defaults to app.timezone)";

    @Autowired
    private Clock clock;

    @Autowired
    private SvgService svgService;

    @Autowired
    private GithubService githubService;

    @Autowired
    private WakaTimeService wakaTimeService;

    @Autowired
    private MusicService musicService;

    @Autowired
    private BadgeService badgeService;

    @Autowired
    private ShowcaseCatalog showcaseCatalog;

    @Autowired
    private TypingService typingService;

    @Autowired
    private CardCacheProperties cardCache = new CardCacheProperties();

    @Autowired(required = false)
    private BorderPolicy borders = new BorderPolicy(false);

    @Value("${stats.weekly-focus.default-mode:real}")
    private String defaultFocusMode;

    @Value("${stats.weekly-focus.hide:" + WeeklyFocus.DEFAULT_HIDDEN + "}")
    private String defaultHiddenLanguages;

    @Value("${stats.weekly-focus.ignored:" + WeeklyFocus.DEFAULT_IGNORED + "}")
    private String ignoredLanguages;

    @Value("${stats.weekly-focus.top:" + WeeklyFocus.DEFAULT_TOP + "}")
    private int defaultFocusTop = WeeklyFocus.DEFAULT_TOP;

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
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Mostrar descrição") @RequestParam(defaultValue = "true") boolean show_description,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        return githubService.fetchRepository(username, repo)
                .map(repository -> {
                    String svg = svgService.generateRepoCard(
                            repository, colors, noBorder, show_description,
                            custom_title, title_size, min_width, max_width);
                    return createSvgResponse(svg, CardCacheProperties.OTHERS);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Repo...", 400, 120, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Repository card failed", e);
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
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        var fetchRepo = new java.util.function.BiFunction<String, String, Mono<com.n33miaz.stats.service.SvgService.SvgMergeItem>>() {
            @Override
            public Mono<com.n33miaz.stats.service.SvgService.SvgMergeItem> apply(String repoName, String customTitle) {
                String repoUrl = "https://github.com/" + username + "/" + repoName;

                return githubService.fetchRepository(username, repoName)
                        .map(repository -> {
                            String svg = svgService.generateRepoCard(
                                    repository, colors, noBorder, true,
                                    customTitle, 30, 300, 400);
                            return new com.n33miaz.stats.service.SvgService.SvgMergeItem(svg, repoUrl);
                        })
                        .switchIfEmpty(Mono.just(new com.n33miaz.stats.service.SvgService.SvgMergeItem(
                                svgService.generateLoadingCard("Repo not found", 300, 150, colors, noBorder),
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
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        if (!"row".equalsIgnoreCase(layout)) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        var showcase = showcaseCatalog.find(project);
        if (showcase.isEmpty()) {
            return Mono.just(ResponseEntity.notFound().build());
        }

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        int maxWidth = Math.max(200, Math.min(width, 4000));
        var preset = showcase.get();
        AtomicBoolean degraded = new AtomicBoolean();

        String frameColor = colors.getOrDefault("border_color", "30363d");
        Mono<SvgService.SvgMergeItem> banner = showcaseBanner(preset.banner(), preset.icon(), colors, degraded)
                .map(item -> noBorder ? item
                        : new SvgService.SvgMergeItem(svgService.withFrame(item.svgContent(), frameColor, 12),
                                item.linkUrl()));
        // Built here so that every pin is admitted on the request thread, then fetched one at a time.
        List<Mono<SvgService.SvgMergeItem>> pinFetches = preset.pins().stream()
                .map(repo -> showcasePin(repo, colors, noBorder, degraded))
                .toList();
        Mono<List<SvgService.SvgMergeItem>> pins = Flux.concat(pinFetches).collectList();

        return Mono.zip(banner, pins).map(tuple -> {
            List<SvgService.SvgMergeItem> items = new ArrayList<>();
            items.add(tuple.getT1());
            items.addAll(tuple.getT2());
            String svg = svgService.mergeSvgsRowScaled(items, 15, maxWidth);
            return degraded.get() ? createSvgResponse(svg, 5) : createSvgResponse(svg, CardCacheProperties.OTHERS);
        });
    }

    private Mono<SvgService.SvgMergeItem> showcaseBanner(ShowcaseCatalog.RepoRef repo, String icon,
            Map<String, String> colors, AtomicBoolean degraded) {
        if (repo == null) {
            BannerTheme neutral = BannerTheme.NEUTRAL;
            return bannerIcon(icon, neutral, degraded)
                    .map(resolved -> new SvgService.SvgMergeItem(
                            svgService.generateProjectBanner(DEFAULT_BANNER_TITLE, DEFAULT_BANNER_SUBTITLE,
                                    DEFAULT_BANNER_TAG, neutral.withDefaults(colors), neutral.link(), resolved),
                            neutral.link()));
        }
        BannerTheme bannerTheme = BannerTheme.of(repo.name());
        String url = "https://github.com/" + repo.owner() + "/" + repo.name();
        return githubService.fetchRepository(repo.owner(), repo.name())
                .flatMap(r -> bannerIcon(icon, bannerTheme, degraded)
                        .map(resolved -> new SvgService.SvgMergeItem(
                                svgService.generateProjectBanner(
                                        r.name(),
                                        r.description() == null || r.description().isBlank() ? DEFAULT_BANNER_SUBTITLE
                                                : r.description(),
                                        r.primaryLanguage() == null ? DEFAULT_BANNER_TAG
                                                : r.primaryLanguage().name(),
                                        bannerTheme.withDefaults(colors), url, resolved),
                                url)))
                .switchIfEmpty(Mono.defer(() -> plainBanner(repo, icon, url, colors, degraded)))
                .onErrorResume(e -> plainBanner(repo, icon, url, colors, degraded));
    }

    private Mono<SvgService.SvgMergeItem> plainBanner(ShowcaseCatalog.RepoRef repo, String icon, String url,
            Map<String, String> colors, AtomicBoolean degraded) {
        degraded.set(true);
        BannerTheme bannerTheme = BannerTheme.of(repo.name());
        return bannerIcon(icon, bannerTheme, degraded)
                .map(resolved -> new SvgService.SvgMergeItem(
                        svgService.generateProjectBanner(repo.name(), DEFAULT_BANNER_SUBTITLE, DEFAULT_BANNER_TAG,
                                bannerTheme.withDefaults(colors), url, resolved),
                        url));
    }

    /**
     * Resolves a requested banner icon: none and monogram pass through, any other value is a badge
     * icon name (same pipeline and fallbacks as the badges). An unknown icon draws none. The book
     * belongs to the lumilivre theme; asked for elsewhere, the theme's own symbol is drawn.
     */
    private Mono<String> bannerIcon(String requested, BannerTheme bannerTheme, AtomicBoolean degraded) {
        if (requested == null || requested.isBlank()
                || SvgService.BANNER_ICON_BOOK.equalsIgnoreCase(requested.trim())) {
            return Mono.just(bannerTheme.icon());
        }
        String name = requested.trim();
        for (String keyword : List.of(SvgService.BANNER_ICON_NONE, SvgService.BANNER_ICON_MONOGRAM)) {
            if (keyword.equalsIgnoreCase(name)) {
                return Mono.just(keyword);
            }
        }
        return Mono.defer(() -> badgeService.getIconBase64(name))
                .map(base64 -> BadgeService.isFallbackIcon(base64) ? SvgService.BANNER_ICON_NONE : base64)
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    degraded.set(true);
                    return SvgService.BANNER_ICON_NONE;
                }))
                .onErrorResume(e -> {
                    degraded.set(true);
                    return Mono.just(SvgService.BANNER_ICON_NONE);
                });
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
    public Mono<ResponseEntity<String>> getProjectBanner(
            @Parameter(description = "Título principal") @RequestParam(defaultValue = DEFAULT_BANNER_TITLE) String title,
            @Parameter(description = "Subtítulo") @RequestParam(defaultValue = DEFAULT_BANNER_SUBTITLE) String subtitle,
            @Parameter(description = "Tag pequena (ex: TCC)") @RequestParam(defaultValue = DEFAULT_BANNER_TAG) String tag,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(description = "Symbol: monogram (default), none or a badge icon name; an unknown name draws none. book is the default of repositories named lumilivre* and only available to them") @RequestParam(required = false) String icon,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Border colour (hex)") @RequestParam(required = false) String border_color,
            @Parameter(description = "Repository the banner is for, name or owner/name; it selects the banner theme (default: the title)") @RequestParam(required = false) String repo,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, null, border_color);
        String frameColor = requestColors(query, theme, null, null, null, null, border_color).getOrDefault("border_color", "30363d");

        BannerTheme bannerTheme = BannerTheme.of(repo == null || repo.isBlank() ? title : repo);
        Map<String, String> colors = bannerTheme.withDefaults(
                requestColors(query, theme, title_color, null, text_color, null, null));
        String linkUrl = bannerTheme.link();

        return bannerIcon(icon, bannerTheme, new AtomicBoolean()).map(resolved -> createSvgResponse(
                noBorder ? svgService.generateProjectBanner(title, subtitle, tag, colors, linkUrl, resolved)
                        : svgService.withFrame(svgService.generateProjectBanner(title, subtitle, tag, colors, linkUrl,
                                resolved), frameColor, 12),
                CardCacheProperties.OTHERS));
    }

    @Operation(summary = "Typing text", description = "Animated SVG (SMIL, no script) that types and deletes each line in turn. "
            + "Parameters: lines = lines separated by ';' (default \"Hello\", at most 10 lines, each cut at 100 characters); "
            + "color = hex text color with or without '#' (default 2f80ed); "
            + "size = font size in px (8-64, default 20); "
            + "width = image width in px (100-1200, default 500); "
            + "theme = color preset used for the text (color overrides it); "
            + "animation = type (default), fade, slide, erase-left or blink; "
            + "cursor = none, bar, underscore or block (default none, bar for blink); cursor_color = hex (default text color); "
            + "center, v_center = true/false to center horizontally/vertically (default false); "
            + "height = image height in px (20-200, default twice the size); "
            + "speed = typing/transition speed multiplier (0.25-4, default 1); pause = hold time multiplier (0.1-5, default 1); "
            + "repeat = true loops, false stops on the last line (default true, false for blink); "
            + "font = courier (default), monospace, sans-serif or serif; weight = 400-900. "
            + "Invalid values fall back to defaults; numbers outside their range are clamped to its limits. Text is XML-escaped.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/typing")
    public ResponseEntity<String> getTyping(
            @Parameter(description = "Lines separated by ';' (max 10 lines, 100 characters each)", example = "Hello;World") @RequestParam(defaultValue = TypingService.DEFAULT_LINE) String lines,
            @Parameter(description = "Text color (hex)", example = "2f80ed") @RequestParam(required = false) String color,
            @Parameter(description = "Font size in px (8-64)", example = "20") @RequestParam(required = false) Integer size,
            @Parameter(description = "Image width in px (100-1200)", example = "500") @RequestParam(required = false) Integer width,
            @Parameter(description = "Color preset for the text; color overrides it") @RequestParam(required = false) String theme,
            @Parameter(description = "Animation: type, fade, slide, erase-left, blink", example = "type") @RequestParam(required = false) String animation,
            @Parameter(description = "Cursor: none, bar, underscore, block") @RequestParam(required = false) String cursor,
            @Parameter(description = "Cursor color (hex), defaults to the text color") @RequestParam(required = false) String cursor_color,
            @Parameter(description = "Center the text horizontally") @RequestParam(required = false) String center,
            @Parameter(description = "Center the text vertically") @RequestParam(required = false) String v_center,
            @Parameter(description = "Image height in px (20-200)") @RequestParam(required = false) String height,
            @Parameter(description = "Hold time multiplier (0.1-5)") @RequestParam(required = false) String pause,
            @Parameter(description = "Speed multiplier (0.25-4)") @RequestParam(required = false) String speed,
            @Parameter(description = "Loop (true) or stop on the last line (false)") @RequestParam(required = false) String repeat,
            @Parameter(description = "Font: courier, monospace, sans-serif, serif") @RequestParam(required = false) String font,
            @Parameter(description = "Font weight (400-900)") @RequestParam(required = false) String weight) {
        TypingService.Options options = new TypingService.Options(color, size, width, theme, animation, cursor,
                cursor_color, center, v_center, height, pause, speed, repeat, font, weight);
        return createSvgResponse(typingService.generateTyping(lines, options), CardCacheProperties.OTHERS);
    }

    @Operation(summary = "Estatísticas Gerais", description = "Card com total de commits, PRs, Issues, Contribuições e Rank (GitHub + WakaTime).")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/stats")
    public Mono<ResponseEntity<String>> getGithubStats(
            @Parameter(description = "IANA time zone (lifetime totals are independent of the zone)") @RequestParam(required = false) String tz,
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime (opcional, usa o mesmo do GitHub se omitido)") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        String finalWakaUser = waka_user != null ? waka_user : username;

        return Mono.zip(
                githubService.fetchUserStats(username),
                allTimeText(finalWakaUser))
                .map(tuple -> {
                    var stats = tuple.getT1();
                    var time = tuple.getT2();
                    var notice = wakaNotice(time.timed());

                    String svg = svgService.withFootnote(
                            svgService.generateStatsCard(stats, colors, noBorder, time.value()),
                            notice.text(), colors);
                    return createStatsResponse(svg, stats, notice);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Stats...", 450, 220, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Stats card failed", e);
                    String errorSvg = svgService.generateTestSvg("Stats Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @Operation(summary = "Streak Stats", description = "Card com sequência de dias codando (Streak) e total de commits do ano.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/streak")
    public Mono<ResponseEntity<String>> getStreakStats(
            @Parameter(description = TIME_ZONE_DESCRIPTION) @RequestParam(required = false) String tz,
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
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, null, text_color, bg_color, border_color);
        putColor(colors, "ring", ring, title_color);
        putColor(colors, "fire", fire, title_color);
        putColor(colors, "currStreakNum", currStreakNum, text_color);
        putColor(colors, "sideNums", sideNums, text_color);
        putColor(colors, "sideLabels", sideLabels);
        putColor(colors, "dates", dates);

        String finalWakaUser = waka_user != null ? waka_user : username;

        ZonedDateTime requestTime = resolveRequestTime(tz);
        Mono<WakaValue<String>> wakaTimeMono;
        if (timeCoded != null && !timeCoded.isEmpty()) {
            wakaTimeMono = Mono.just(new WakaValue<>(timeCoded, null));
        } else {
            wakaTimeMono = todayText(finalWakaUser, requestTime);
        }

        return Mono.zip(githubService.fetchStreakStats(username, requestTime), wakaTimeMono)
                .map(tuple -> {
                    var stats = tuple.getT1();
                    var time = tuple.getT2();
                    var notice = wakaNotice(time.timed());
                    String svg = svgService.withFootnote(
                            svgService.generateStreakCard(stats, colors, noBorder, time.value(),
                                    requestTime.toLocalTime()),
                            notice.text(), colors);
                    return createStatsResponse(svg, notice);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Streak...", 450, 220, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Streak card failed", e);
                    String errorSvg = svgService.generateTestSvg("Streak Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    @Operation(summary = "Layout Stats + Streak", description = "Combina o card de Stats e o card de Streak em uma única imagem horizontal.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/layout/stats")
    public Mono<ResponseEntity<String>> getCombinedStats(
            @Parameter(description = TIME_ZONE_DESCRIPTION) @RequestParam(required = false) String tz,
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        putColor(colors, "ring", title_color);
        putColor(colors, "fire", title_color);
        putColor(colors, "currStreakNum", text_color);
        putColor(colors, "sideNums", text_color);
        ElementColors.apply(colors, query);

        String finalWakaUser = waka_user != null ? waka_user : username;

        ZonedDateTime requestTime = resolveRequestTime(tz);

        return Mono.zip(
                githubService.fetchUserStats(username),
                allTimeText(finalWakaUser),
                githubService.fetchStreakStats(username, requestTime),
                todayText(finalWakaUser, requestTime))
                .map(tuple -> {
                    var allTime = tuple.getT2();
                    var today = tuple.getT4();
                    var allTimeNotice = wakaNotice(allTime.timed());
                    var todayNotice = wakaNotice(today.timed());
                    // Both cards share one height, full as soon as either shows its coding time badge.
                    int height = svgService.statsCardHeight(
                            StringUtils.hasLength(allTime.value()) || StringUtils.hasLength(today.value()));
                    String stats = svgService.withFootnote(
                            svgService.generateStatsCard(tuple.getT1(), colors, noBorder, allTime.value(), height),
                            allTimeNotice.text(), colors);
                    String streak = svgService.withFootnote(
                            svgService.generateStreakCard(tuple.getT3(), colors, noBorder, today.value(),
                                    requestTime.toLocalTime(), height),
                            todayNotice.text(), colors);
                    String merged = svgService.mergeSvgsHorizontal(List.of(
                            new SvgService.SvgMergeItem(stats, null),
                            new SvgService.SvgMergeItem(streak, null)), 5);
                    return createStatsResponse(merged, tuple.getT1(), allTimeNotice, todayNotice);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Stats...", 905, 220, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Combined stats layout failed", e);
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
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, null, border_color);

        Map<String, String> colors = requestColors(query, theme, null, null, text_color, bg_color, border_color);

        String finalLabel = (label != null) ? label : icon.substring(0, 1).toUpperCase() + icon.substring(1);

        return badgeService.getIconBase64(icon)
                .defaultIfEmpty("")
                .map(base64 -> {
                    String svg = svgService.generateStandaloneBadge(finalLabel, base64, colors, safeLink(link), noBorder);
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
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, null, border_color);

        Map<String, String> colors = requestColors(query, theme, null, null, text_color, bg_color, border_color);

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
            String svg = svgService.generateBadgesGrid(items, width, gap, colors, noBorder);
            return createSvgResponse(svg, CardCacheProperties.BADGES);
        });
    }

    @Operation(summary = "Top Linguagens", description = "Gráfico de rosca mostrando linguagens mais usadas.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/langs")
    public Mono<ResponseEntity<String>> getLanguagesCard(
            @Parameter(description = "IANA time zone (the weekly aggregate uses WakaTime's reporting range)") @RequestParam(required = false) String tz,
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Weekly focus mode: real (WakaTime's own shares, the rest in an Other row), time, code, grouped or hybrid (default: stats.weekly-focus.default-mode, real)") @RequestParam(required = false) String focus,
            @Parameter(description = "Comma-separated languages hidden from the weekly focus; in real mode they join the Other row, in the other modes their time goes to the remaining languages; empty hides none (default: stats.weekly-focus.hide, none)") @RequestParam(required = false) String hide,
            @Parameter(description = "Languages listed before the Other row in real mode, 1-5 (default: stats.weekly-focus.top, 5)") @RequestParam(required = false) Integer focus_top,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        WeeklyFocus.Mode focusMode = WeeklyFocus.Mode.parse(focus, WeeklyFocus.Mode.parse(defaultFocusMode));
        Set<String> handedOver = new HashSet<>(WeeklyFocus.parseNames(ignoredLanguages));
        handedOver.addAll(WeeklyFocus.parseNames(hide != null ? hide : defaultHiddenLanguages));
        int focusTop = WeeklyFocus.clampTop(focus_top != null ? focus_top : defaultFocusTop);
        String finalWakaUser = waka_user != null ? waka_user : username;

        String linkUrl = "https://wakatime.com/@" + finalWakaUser;

        boolean usesCode = focusMode == WeeklyFocus.Mode.CODE || focusMode == WeeklyFocus.Mode.HYBRID;
        Mono<Map<String, Long>> codeBytes = usesCode ? weeklyCodeBytes(username) : Mono.just(Map.of());

        var noFocus = new com.n33miaz.stats.dto.WakaTimeStatsResponse.Data(
                Collections.emptyList(), Collections.emptyList(), null);

        return Mono.zip(
                githubService.fetchTopLanguages(username),
                wakaTimeService.getWeeklyStats(finalWakaUser)
                        .map(timed -> new WakaValue<>(timed.data() == null ? noFocus : timed.data().data(), timed))
                        .defaultIfEmpty(new WakaValue<>(noFocus, null)),
                codeBytes)
                .map(tuple -> {
                    var ghLangs = tuple.getT1();
                    var waka = tuple.getT2();
                    var notice = wakaNotice(waka.timed());
                    String svg = svgService.withFootnote(
                            svgService.generateLanguageCard(ghLangs, waka.value(), colors, noBorder, linkUrl, focusMode,
                                    handedOver, focusTop, tuple.getT3()),
                            notice.text(), colors);
                    return createStatsResponse(svg, notice);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Langs...", 800, 215, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Languages card failed", e);
                    String errorSvg = svgService.generateTestSvg("Lang Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    /** Code changed this week per language; never fails, an empty map keeps the time split. */
    private Mono<Map<String, Long>> weeklyCodeBytes(String username) {
        Mono<Map<String, Long>> bytes = githubService.fetchWeeklyCodeBytes(username);
        return (bytes == null ? Mono.<Map<String, Long>>empty() : bytes)
                .onErrorResume(e -> Mono.empty())
                .defaultIfEmpty(Map.of());
    }

    @Operation(summary = "Gráfico de Contribuição", description = "Gráfico de área mostrando commits e tempo de código nos últimos 7 dias.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/graph")
    public Mono<ResponseEntity<String>> getContributionGraph(
            @Parameter(description = TIME_ZONE_DESCRIPTION) @RequestParam(required = false) String tz,
            @Parameter(description = "Usuário GitHub") @RequestParam String username,
            @Parameter(description = "Usuário WakaTime") @RequestParam(required = false) String waka_user,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Janela em dias: 7, 30 ou 90 (outro valor usa 7)") @RequestParam(required = false) String days,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(description = "Draw the coding hours line; false also skips WakaTime") @RequestParam(defaultValue = "true") boolean show_hours,
            @Parameter(description = "Hex colour of the coding hours line (default 39d353)") @RequestParam(required = false) String hours_color,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);
        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);
        putColor(colors, "hours_color", hours_color);

        String finalWakaUser = waka_user != null ? waka_user : username;
        int window = resolveGraphDays(days);
        ZonedDateTime requestTime = resolveRequestTime(tz);

        var noHours = new WakaValue<>(new com.n33miaz.stats.dto.WakaTimeSummaryResponse(Collections.emptyList()), null);
        var codingHours = show_hours
                ? wakaTimeService.getDailySummaries(finalWakaUser, window, requestTime)
                        .map(timed -> new WakaValue<>(timed.data() == null ? noHours.value() : timed.data(), timed))
                        .defaultIfEmpty(noHours)
                : Mono.just(noHours);

        return Mono.zip(githubService.fetchContributions(username), codingHours)
                .map(tuple -> {
                    var githubData = tuple.getT1();
                    var waka = tuple.getT2();
                    var notice = wakaNotice(waka.timed());
                    String svg = svgService.withFootnote(
                            svgService.generateContributionGraph(githubData, waka.value(), colors, noBorder,
                                    username, window, requestTime.toLocalDate(), show_hours),
                            notice.text(), colors);
                    return createStatsResponse(svg, notice);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Graph...", 800, 300, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }));
    }

    private ZonedDateTime resolveRequestTime(String tz) {
        ZoneId zone = tz != null && TIME_ZONES.contains(tz) ? ZoneId.of(tz) : clock.getZone();
        return ZonedDateTime.now(clock.withZone(zone));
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

    @Operation(summary = "Dashboard de Música (ListenBrainz ou Last.fm)", description = "Mostra a música tocando agora e top artistas. A fonte vem de music.source.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/music")
    public Mono<ResponseEntity<String>> getMusicCard(
            @Parameter(description = "Usuário da fonte de música") @RequestParam String user,
            @Parameter(description = "Período") @RequestParam(required = false, defaultValue = "7day") String period,
            @Parameter(description = "Cor do título") @RequestParam(required = false) String title_color,
            @Parameter(description = "Cor dos ícones") @RequestParam(required = false) String icon_color,
            @Parameter(description = "Cor do texto") @RequestParam(required = false) String text_color,
            @Parameter(description = "Cor de fundo") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Cor da borda") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(hidden = true) @RequestParam Map<String, String> query) {
        boolean noBorder = borders.hide(border, hide_border, border_color);

        Map<String, String> colors = requestColors(query, theme, title_color, icon_color, text_color, bg_color, border_color);

        String periodText = switch (period) {
            case "overall" -> "All Time";
            case "7day" -> "7 Days";
            case "1month" -> "1 Month";
            case "3month" -> "3 Months";
            case "12month" -> "1 Year";
            default -> "7 Days";
        };

        String linkUrl = musicService.profileUrl(user);

        return musicService.getDashboardData(user, period)
                .map(data -> {
                    String svg = svgService.generateMusicDashboard(data, colors, noBorder, periodText, linkUrl);
                    return createSvgResponse(svg, CardCacheProperties.MUSIC);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    String loadingSvg = svgService.generateLoadingCard("Loading Music...", 800, 215, colors,
                            noBorder);
                    return Mono.just(createSvgResponse(loadingSvg, 5));
                }))
                .onErrorResume(e -> {
                    log.error("Music card failed", e);
                    String errorSvg = svgService.generateTestSvg("Music Error: " + e.getMessage());
                    return Mono.just(new ResponseEntity<>(errorSvg, HttpStatus.BAD_REQUEST));
                });
    }

    private record WakaValue<T>(T value, Timed<?> timed) {
    }

    private record WakaNotice(String text, Timed<?> freshData) {
    }

    private WakaNotice wakaNotice(Timed<?> timed) {
        String text = timed == null ? null : wakaTimeService.dataAgeNotice(timed);
        return new WakaNotice(text, text == null ? timed : null);
    }

    private Mono<WakaValue<String>> allTimeText(String wakaUser) {
        return wakaTimeService.getAllTimeStats(wakaUser)
                .map(timed -> {
                    var res = timed.data();
                    String text = (res != null && res.data() != null && res.data().text() != null)
                            ? res.data().text() : "";
                    return new WakaValue<>(text, timed);
                })
                .defaultIfEmpty(new WakaValue<>("", null));
    }

    private Mono<WakaValue<String>> todayText(String wakaUser, ZonedDateTime requestTime) {
        return wakaTimeService.getDailySummaries(wakaUser, 0, requestTime)
                .map(timed -> {
                    var response = timed.data();
                    String text = "";
                    if (response != null && response.data() != null && !response.data().isEmpty()) {
                        var todayData = response.data().get(response.data().size() - 1);
                        if (todayData.grandTotal() != null) text = todayData.grandTotal().text();
                    }
                    return new WakaValue<>(text, timed);
                })
                .defaultIfEmpty(new WakaValue<>("", null));
    }

    /** Theme colours overridden by the valid colour parameters of the request. */
    private static Map<String, String> requestColors(Map<String, String> query, String theme, String title, String icon, String text, String bg,
            String border) {
        Map<String, String> colors = new HashMap<>(Themes.colors(theme));
        putColor(colors, "title_color", title);
        putColor(colors, "icon_color", icon);
        putColor(colors, "text_color", text);
        putColor(colors, "bg_color", bg);
        putColor(colors, "border_color", border);
        ElementColors.apply(colors, query);
        return colors;
    }

    /** Only way a request value becomes a colour (written into the SVG as is): first hex wins. */
    private static void putColor(Map<String, String> colors, String key, String... candidates) {
        for (String value : candidates) {
            if (ElementColors.isHex(value)) {
                colors.put(key, value);
                return;
            }
        }
    }

    private static String safeLink(String link) {
        return link != null && SAFE_LINK.matcher(link).find() ? link : null;
    }

    private ResponseEntity<String> createSvgResponse(String svg, String cardType) {
        return createSvgResponse(svg, cardCache.maxAgeFor(cardType));
    }

    private ResponseEntity<String> createStatsResponse(String svg, WakaNotice... notices) {
        return createStatsResponse(svg, null, notices);
    }

    /** A card drawn without its commit count expires when the count is due to be asked for again. */
    private ResponseEntity<String> createStatsResponse(String svg, GithubService.StatsData stats, WakaNotice... notices) {
        long maxAge = cardCache.maxAgeFor(CardCacheProperties.STATS);
        if (stats != null && stats.retryCommitsAt() != null) {
            Duration remaining = Duration.between(clock.instant(), stats.retryCommitsAt());
            maxAge = Math.min(maxAge, Math.max(0, remaining.toSeconds()));
        }
        for (WakaNotice notice : notices) {
            if (notice.freshData() == null) continue;
            Duration remaining = wakaTimeService.timeUntilStale(notice.freshData());
            if (remaining != null) maxAge = Math.min(maxAge, Math.max(0, remaining.toSeconds()));
        }
        return createSvgResponse(svg, (int) maxAge);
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
