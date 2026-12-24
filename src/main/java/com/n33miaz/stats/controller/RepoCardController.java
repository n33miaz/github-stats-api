package com.n33miaz.stats.controller;

import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.RepoCardService;
import com.n33miaz.stats.theme.Themes;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api")
@Tag(name = "Stats Generator")
public class RepoCardController {

    private static final Logger log = LoggerFactory.getLogger(RepoCardController.class);

    static final double DEFAULT_SECONDS = 3;
    /** Short, because a repository may also be unavailable for a moment only. */
    private static final int UNAVAILABLE_SECONDS = 60;
    private static final String UNAVAILABLE = "Repository unavailable";

    private static final Pattern REPOSITORY_NAME = Pattern.compile("(?!\\.{1,2}$)[A-Za-z0-9._-]{1,100}");
    private static final Pattern HEX_COLOR = Pattern.compile("(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})");
    private static final Map<String, String> DEFAULTS = Map.of("bg_color", "0d1117", "title_color", "58a6ff",
            "text_color", "8b949e", "icon_color", "2ea043", "border_color", "30363d");

    private final RepoCardService repoCardService;
    private final GithubService githubService;
    private final CardCacheProperties cardCache;
    private final BorderPolicy borders;

    public RepoCardController(RepoCardService repoCardService, GithubService githubService,
            CardCacheProperties cardCache, BorderPolicy borders) {
        this.repoCardService = repoCardService;
        this.githubService = githubService;
        this.cardCache = cardCache;
        this.borders = borders;
    }

    @Operation(summary = "Repository card", description = "SVG card of one repository for project pages: name, "
            + "description, main language, stars and forks. animation: draw (default, a line draws itself behind the "
            + "text, CSS only) or none; the card is still for readers who prefer reduced motion. The line is "
            + "decorative and depends only on the repository name. A repository that cannot be read gives a neutral "
            + "card that does not tell the reason. Invalid values fall back to the default.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/repo")
    public Mono<ResponseEntity<String>> getRepositoryCard(
            @Parameter(description = "GitHub user who owns the repository", required = true) @RequestParam(required = false) String username,
            @Parameter(description = "Repository name", required = true) @RequestParam(required = false) String repo,
            @Parameter(description = "draw or none (default draw)") @RequestParam(required = false) String animation,
            @Parameter(description = "Seconds until the line is complete (0.5-20, default 3)") @RequestParam(required = false) String duration,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(description = "Background colour (hex)") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Title colour (hex)") @RequestParam(required = false) String title_color,
            @Parameter(description = "Text and icon colour (hex)") @RequestParam(required = false) String text_color,
            @Parameter(description = "Colour the line starts with, fading to the title colour (hex, default: the theme's icon colour)") @RequestParam(required = false) String line_color,
            @Parameter(description = "Border colour (hex)") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (border wins when both are given)") @RequestParam(required = false) String hide_border,
            @Parameter(description = StatsController.BORDER_DESCRIPTION) @RequestParam(required = false) String border) {

        Map<String, String> preset = Themes.colors(theme);
        RepoCardService.Options options = new RepoCardService.Options(RepoCardService.Animation.parse(animation),
                seconds(duration), color(bg_color, preset, "bg_color"), color(title_color, preset, "title_color"),
                color(text_color, preset, "text_color"), color(line_color, preset, "icon_color"),
                color(border_color, preset, "border_color"),
                borders.hide(flag(border), flag(hide_border), hexOr(border_color, null)));

        if (username == null || username.isBlank()) {
            return Mono.just(missing("username", options));
        }
        if (repo == null || repo.isBlank()) {
            return Mono.just(missing("repo", options));
        }
        String name = repo.strip();
        if (!REPOSITORY_NAME.matcher(name).matches()) {
            return Mono.just(unavailable(options));
        }
        return githubService.fetchReadableRepository(username, name)
                .map(repository -> svgResponse(repoCardService.render(repository, options),
                        cardCache.maxAgeFor(CardCacheProperties.OTHERS)))
                .switchIfEmpty(Mono.fromSupplier(() -> unavailable(options)))
                .onErrorResume(e -> {
                    log.warn("Repository card failed: {}", e.getMessage());
                    return Mono.just(unavailable(options));
                });
    }

    private ResponseEntity<String> missing(String parameter, RepoCardService.Options options) {
        return svgResponse(repoCardService.renderNotice("Missing parameter: " + parameter, options),
                cardCache.maxAgeFor(CardCacheProperties.OTHERS));
    }

    private ResponseEntity<String> unavailable(RepoCardService.Options options) {
        return svgResponse(repoCardService.renderNotice(UNAVAILABLE, options), UNAVAILABLE_SECONDS);
    }

    private static String color(String requested, Map<String, String> preset, String name) {
        return hexOr(requested, preset.getOrDefault(name, DEFAULTS.get(name)));
    }

    private static String hexOr(String requested, String fallback) {
        if (requested == null) {
            return fallback;
        }
        String value = requested.strip();
        value = value.startsWith("#") ? value.substring(1) : value;
        return HEX_COLOR.matcher(value).matches() ? value : fallback;
    }

    private static double seconds(String raw) {
        try {
            double value = raw == null ? DEFAULT_SECONDS : Double.parseDouble(raw);
            return Double.isNaN(value) ? DEFAULT_SECONDS : Math.max(0.5, Math.min(value, 20));
        } catch (NumberFormatException e) {
            return DEFAULT_SECONDS;
        }
    }

    /** Null for a missing or unknown value, which leaves the choice to the next rule. */
    private static Boolean flag(String raw) {
        return switch (raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "on" -> Boolean.TRUE;
            case "false", "0", "no", "off" -> Boolean.FALSE;
            default -> null;
        };
    }

    private static ResponseEntity<String> svgResponse(String svg, int maxAge) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "image/svg+xml");
        headers.add("Cache-Control", "public, max-age=" + Math.max(maxAge, 0));
        return new ResponseEntity<>(svg, headers, HttpStatus.OK);
    }
}
