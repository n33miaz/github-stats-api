package com.n33miaz.stats.controller;

import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.RhythmService;
import com.n33miaz.stats.service.SvgService;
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

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Every parameter is read as text, so that a malformed value falls back to its default instead of an error page. */
@RestController
@RequestMapping("/api")
@Tag(name = "Stats Generator")
public class RhythmController {

    private static final Logger log = LoggerFactory.getLogger(RhythmController.class);

    static final double DEFAULT_SECONDS = 2;
    private static final int RETRY_SECONDS = 5;

    private static final Pattern HEX_COLOR = Pattern.compile("(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})");
    private static final Map<String, String> DEFAULTS = Map.of("bg_color", "0d1117", "title_color", "58a6ff",
            "text_color", "8b949e", "icon_color", "2ea043", "border_color", "30363d");

    private final RhythmService rhythmService;
    private final GithubService githubService;
    private final SvgService svgService;
    private final CardCacheProperties cardCache;
    private final BorderPolicy borders;
    private final Clock clock;

    public RhythmController(RhythmService rhythmService, GithubService githubService, SvgService svgService,
            CardCacheProperties cardCache, BorderPolicy borders, Clock clock) {
        this.rhythmService = rhythmService;
        this.githubService = githubService;
        this.svgService = svgService;
        this.cardCache = cardCache;
        this.borders = borders;
        this.clock = clock;
    }

    @Operation(summary = "Weekday rhythm", description = "SVG card with the contributions of the last year by weekday: "
            + "the share and count of each day, the strongest day and the total. layout: radial (default, one petal per "
            + "day around a ring) or bars. Lengths are relative to the strongest day; ties go to the earliest day from "
            + "Monday. animation: draw (default, the days draw themselves in turn, CSS only) or none; the card is still "
            + "for readers who prefer reduced motion. Invalid values fall back to the default.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/rhythm")
    public Mono<ResponseEntity<String>> getRhythm(
            @Parameter(description = "GitHub user", required = true) @RequestParam(required = false) String username,
            @Parameter(description = "radial or bars (default radial)") @RequestParam(required = false) String layout,
            @Parameter(description = "First day of the chart: monday or sunday (default monday)") @RequestParam(required = false) String week_start,
            @Parameter(description = "draw or none (default draw)") @RequestParam(required = false) String animation,
            @Parameter(description = "Seconds until the last day is drawn (0.5-20, default 2)") @RequestParam(required = false) String duration,
            @Parameter(description = "Card title, shortened to fit (default: Weekday rhythm)") @RequestParam(required = false) String custom_title,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme,
            @Parameter(description = "Background colour (hex)") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Title colour (hex)") @RequestParam(required = false) String title_color,
            @Parameter(description = "Text colour (hex)") @RequestParam(required = false) String text_color,
            @Parameter(description = "Petal or bar colour (hex, default: the theme's icon colour)") @RequestParam(required = false) String bar_color,
            @Parameter(description = "Colour of the strongest day (hex, default: the title colour)") @RequestParam(required = false) String best_color,
            @Parameter(description = "Border colour (hex)") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (border wins when both are given)") @RequestParam(required = false) String hide_border,
            @Parameter(description = StatsController.BORDER_DESCRIPTION) @RequestParam(required = false) String border) {

        Map<String, String> preset = Themes.colors(theme);
        String title = color(title_color, preset, "title_color");
        RhythmService.Options options = new RhythmService.Options(RhythmService.Layout.parse(layout),
                RhythmService.Animation.parse(animation), seconds(duration), weekStart(week_start), custom_title,
                color(bg_color, preset, "bg_color"), title,
                color(text_color, preset, "text_color"), color(bar_color, preset, "icon_color"),
                hexOr(best_color, title), color(border_color, preset, "border_color"),
                borders.hide(flag(border), flag(hide_border), hexOr(border_color, null)));

        if (username == null || username.isBlank()) {
            return Mono.just(svgResponse(rhythmService.renderNotice("Missing parameter: username", options),
                    cardCache.maxAgeFor(CardCacheProperties.STATS)));
        }
        return githubService.fetchContributions(username)
                .map(calendar -> svgResponse(rhythmService.render(calendar, lastDay(), options),
                        cardCache.maxAgeFor(CardCacheProperties.STATS)))
                .switchIfEmpty(Mono.fromSupplier(() -> loading(options)))
                .onErrorResume(e -> {
                    log.warn("Rhythm card failed: {}", e.getMessage());
                    return Mono.just(loading(options));
                });
    }

    /** The calendar may already hold the next UTC day while the local date is still behind. */
    private LocalDate lastDay() {
        LocalDate local = LocalDate.now(clock);
        LocalDate utc = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        return local.isAfter(utc) ? local : utc;
    }

    private ResponseEntity<String> loading(RhythmService.Options o) {
        Map<String, String> colors = Map.of("bg_color", o.bg(), "text_color", o.text(), "border_color", o.border(),
                "title_color", o.titleColor());
        return svgResponse(svgService.generateLoadingCard("Loading Weekday Rhythm...", RhythmService.WIDTH,
                RhythmService.HEIGHT, colors, o.hideBorder(),
                o.animation() == RhythmService.Animation.NONE ? SvgService.LoadingMotion.NONE
                        : SvgService.LoadingMotion.REDUCIBLE), RETRY_SECONDS);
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

    private static DayOfWeek weekStart(String raw) {
        return raw != null && "sunday".equalsIgnoreCase(raw.strip()) ? DayOfWeek.SUNDAY : DayOfWeek.MONDAY;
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
