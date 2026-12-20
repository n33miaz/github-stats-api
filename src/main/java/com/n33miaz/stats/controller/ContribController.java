package com.n33miaz.stats.controller;

import com.n33miaz.stats.config.CardCacheProperties;
import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import com.n33miaz.stats.service.ContribService;
import com.n33miaz.stats.service.GithubService;
import com.n33miaz.stats.service.SvgService;
import com.n33miaz.stats.service.WakaTimeService;
import com.n33miaz.stats.service.WakaTimeService.Timed;
import com.n33miaz.stats.theme.Themes;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api")
@Tag(name = "Stats Generator")
public class ContribController {

    private static final Logger log = LoggerFactory.getLogger(ContribController.class);

    static final int DEFAULT_CELL = 11;
    static final int DEFAULT_GAP = 3;
    static final int DEFAULT_SNAKE_LENGTH = 4;
    static final String DEFAULT_SNAKE_COLOR = "f78166";

    private static final Pattern HEX_COLOR = Pattern.compile("^(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    private static final Map<String, String> DARK = Map.of("bg_color", "0d1117", "text_color", "8b949e",
            "border_color", "30363d");
    private static final Map<String, String> LIGHT = Map.of("bg_color", "ffffff", "text_color", "57606a",
            "border_color", "d0d7de");

    private final ContribService contribService;
    private final GithubService githubService;
    private final WakaTimeService wakaTimeService;
    private final SvgService svgService;
    private final CardCacheProperties cardCache;
    private final Clock clock;
    private final String defaultTimeDays;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BorderPolicy borders = new BorderPolicy(false);

    public ContribController(ContribService contribService, GithubService githubService,
            WakaTimeService wakaTimeService, SvgService svgService, CardCacheProperties cardCache, Clock clock,
            @Value("${stats.contrib.time-days:7}") String defaultTimeDays) {
        this.contribService = contribService;
        this.githubService = githubService;
        this.wakaTimeService = wakaTimeService;
        this.svgService = svgService;
        this.cardCache = cardCache;
        this.clock = clock;
        this.defaultTimeDays = defaultTimeDays;
    }

    @Operation(summary = "Contribution grid", description = "SVG grid of the last 53 weeks of contributions, animated "
            + "with SMIL/CSS only (no script). animation: snake (default, a snake walks the grid and eats the days "
            + "with contributions), wave, fill (cells appear in sequence), pulse or none. metric: contributions "
            + "(default), time (WakaTime coded time per day, only inside the WakaTime window given by days) or both "
            + "(contributions in the grid, total coded time in the caption). Levels: 0 for an empty day, otherwise "
            + "ceil(4 * value / max). A full year stays under " + ContribService.MAX_BYTES + " bytes.")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/svg+xml"))
    @GetMapping("/contrib")
    public Mono<ResponseEntity<String>> getContributionGrid(
            @Parameter(description = "GitHub user") @RequestParam String username,
            @Parameter(description = "WakaTime user (default: username)") @RequestParam(required = false) String waka_user,
            @Parameter(description = "snake, wave, fill, pulse or none (default snake)") @RequestParam(required = false) String animation,
            @Parameter(description = "contributions, time or both (default contributions)") @RequestParam(required = false) String metric,
            @Parameter(description = "WakaTime window in days: 7, 30 or 90 (default: stats.contrib.time-days, 7)") @RequestParam(required = false) String days,
            @Parameter(description = "Level colours: dark or light (default: light for theme=light, else dark)") @RequestParam(required = false) String scheme,
            @Parameter(description = "Five comma-separated hex colours, level 0 to 4; invalid entries keep the scheme") @RequestParam(required = false) String levels,
            @Parameter(description = "Cell size in px (4-24, default 11)") @RequestParam(required = false) Integer cell,
            @Parameter(description = "Gap between cells in px (0-8, default 3)") @RequestParam(required = false) Integer gap,
            @Parameter(description = "Animation cycle in seconds (1-120; default snake 20, wave 4, fill 3, pulse 2)") @RequestParam(required = false) Double duration,
            @Parameter(description = "Snake body length in cells (1-20, default 4)") @RequestParam(required = false) Integer snake_length,
            @Parameter(description = "Snake colour (default: theme title colour, else f78166)") @RequestParam(required = false) String snake_color,
            @Parameter(description = "Background colour") @RequestParam(required = false) String bg_color,
            @Parameter(description = "Caption colour") @RequestParam(required = false) String text_color,
            @Parameter(description = "Border colour") @RequestParam(required = false) String border_color,
            @Parameter(description = "Hide the border (kept for old links; border wins when both are given)") @RequestParam(required = false) Boolean hide_border,
            @Parameter(description = StatsController.BORDER_DESCRIPTION) @RequestParam(required = false) Boolean border,
            @Parameter(description = "Hide the caption and legend") @RequestParam(defaultValue = "false") boolean hide_caption,
            @Parameter(description = "Color preset: n33miaz, light, tokyonight, dracula, nord") @RequestParam(required = false) String theme) {

        boolean light = scheme == null ? "light".equalsIgnoreCase(theme == null ? "" : theme.strip())
                : "light".equalsIgnoreCase(scheme.strip());
        Map<String, String> base = light ? LIGHT : DARK;
        Map<String, String> preset = Themes.colors(theme);
        ContribService.Animation anim = ContribService.Animation.parse(animation);
        ContribService.Metric m = ContribService.Metric.parse(metric);
        int timeDays = StatsController.resolveGraphDays(days != null ? days : defaultTimeDays);

        ContribService.Options options = new ContribService.Options(anim, m,
                clamp(cell, DEFAULT_CELL, 4, 24), clamp(gap, DEFAULT_GAP, 0, 8),
                duration == null || duration.isNaN() ? anim.defaultSeconds : Math.max(1, Math.min(duration, 120)),
                levelColors(levels, light ? ContribService.LIGHT_LEVELS : ContribService.DARK_LEVELS),
                color(bg_color, preset.get("bg_color"), base.get("bg_color")),
                color(text_color, preset.get("text_color"), base.get("text_color")),
                color(border_color, preset.get("border_color"), base.get("border_color")),
                color(snake_color, preset.get("title_color"), DEFAULT_SNAKE_COLOR),
                borders.hide(border, hide_border, border_color), hide_caption, clamp(snake_length, DEFAULT_SNAKE_LENGTH, 1, 20), timeDays);

        String wakaUser = waka_user != null ? waka_user : username;
        Mono<Optional<GithubContributionResponse>> calendar = m.needsCalendar()
                ? githubService.fetchContributions(username).map(Optional::of)
                : Mono.just(Optional.empty());
        Mono<Optional<Timed<WakaTimeSummaryResponse>>> time = m.needsTime()
                ? wakaTimeService.getDailySummaries(wakaUser, timeDays).singleOptional()
                : Mono.just(Optional.empty());

        return Mono.zip(calendar, time)
                .map(t -> renderResponse(t.getT1().orElse(null), t.getT2().orElse(null), options))
                .switchIfEmpty(Mono.fromSupplier(() -> loading(options)))
                .onErrorResume(e -> {
                    log.warn("Contribution grid failed: {}", e.getMessage());
                    return Mono.just(loading(options));
                });
    }

    private ResponseEntity<String> renderResponse(GithubContributionResponse calendar,
            Timed<WakaTimeSummaryResponse> time, ContribService.Options options) {
        String note = time == null ? null : wakaTimeService.dataAgeNotice(time);
        String svg = contribService.render(calendar, time == null ? null : time.data(), LocalDate.now(clock),
                options, note != null);
        int maxAge = cardCache.maxAgeFor(CardCacheProperties.STATS);
        if (note != null) {
            svg = svgService.withFootnote(svg, note, Map.of("text_color", options.text()));
        } else if (time != null) {
            Duration remaining = wakaTimeService.timeUntilStale(time);
            if (remaining != null) {
                maxAge = (int) Math.min(maxAge, Math.max(0, remaining.toSeconds()));
            }
        }
        return svgResponse(svg, maxAge);
    }

    private ResponseEntity<String> loading(ContribService.Options o) {
        Map<String, String> colors = Map.of("bg_color", o.bg(), "text_color", o.text(), "border_color", o.border(),
                "title_color", o.snake());
        return svgResponse(svgService.generateLoadingCard("Loading Contributions...", 760, 140, colors,
                o.hideBorder()), 5);
    }

    static List<String> levelColors(String raw, List<String> scheme) {
        List<String> result = new ArrayList<>(scheme);
        if (raw != null) {
            String[] parts = raw.split(",", -1);
            for (int i = 0; i < Math.min(parts.length, result.size()); i++) {
                String value = parts[i].strip();
                if (value.startsWith("#")) {
                    value = value.substring(1);
                }
                if (HEX_COLOR.matcher(value).matches()) {
                    result.set(i, value.toLowerCase(Locale.ROOT));
                }
            }
        }
        return List.copyOf(result);
    }

    /** First candidate that is a valid hex colour; the last one is the trusted default. */
    private static String color(String... candidates) {
        for (String value : candidates) {
            if (value != null && HEX_COLOR.matcher(value).matches()) {
                return value;
            }
        }
        return candidates[candidates.length - 1];
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(value, max));
    }

    private static ResponseEntity<String> svgResponse(String svg, int maxAge) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Content-Type", "image/svg+xml");
        headers.add("Cache-Control", "public, max-age=" + Math.max(maxAge, 0));
        return new ResponseEntity<>(svg, headers, HttpStatus.OK);
    }
}
