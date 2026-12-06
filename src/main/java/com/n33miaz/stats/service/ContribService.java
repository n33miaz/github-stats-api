package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders the contribution calendar of the last {@value #WEEKS} weeks as an SVG grid, optionally animated with
 * SMIL or CSS only (no script). A full year with every animation stays under {@value #MAX_BYTES} bytes.
 *
 * <p>
 * Levels: 0 for an empty day, otherwise {@code ceil(4 * value / max)} clamped to 1..4.
 */
@Service
public class ContribService {

    public static final int WEEKS = 53;
    public static final int DAYS = 7;
    public static final int MAX_BYTES = 150_000;
    public static final List<String> DARK_LEVELS = List.of("161b22", "0e4429", "006d32", "26a641", "39d353");
    public static final List<String> LIGHT_LEVELS = List.of("ebedf0", "9be9a8", "40c463", "30a14e", "216e39");

    static final double SNAKE_MOVE_SHARE = 0.85;
    private static final int PAD = 10;
    private static final int CAPTION_HEIGHT = 22;
    private static final int CAPTION_LINE_HEIGHT = 16;
    private static final int COMBINED_CAPTION_MIN_WIDTH = 500;
    private static final int LEGEND_MIN_WIDTH = 600;

    public enum Animation {
        SNAKE(20), WAVE(4), FILL(3), PULSE(2), NONE(0);

        public final double defaultSeconds;

        Animation(double defaultSeconds) {
            this.defaultSeconds = defaultSeconds;
        }

        public static Animation parse(String raw) {
            return parseEnum(Animation.class, raw, SNAKE);
        }
    }

    public enum Metric {
        CONTRIBUTIONS, TIME, BOTH;

        public static Metric parse(String raw) {
            return parseEnum(Metric.class, raw, CONTRIBUTIONS);
        }

        public boolean needsCalendar() {
            return this != TIME;
        }

        public boolean needsTime() {
            return this != CONTRIBUTIONS;
        }
    }

    /**
     * Rendering options; colours are hex without '#', already validated.
     *
     * @param levels     five colours, from the empty level 0 to level 4
     * @param seconds    animation cycle length in seconds
     * @param timeDays   WakaTime window in days, shown in the caption
     */
    public record Options(Animation animation, Metric metric, int cell, int gap, double seconds,
            List<String> levels, String bg, String text, String border, String snake, boolean hideBorder,
            boolean hideCaption, int snakeLength, int timeDays) {
    }

    record Cell(int col, int row, double value, int level) {
    }

    /**
     * @param calendar GitHub contribution calendar (null when the metric is time)
     * @param waka     WakaTime daily summaries (null when the metric is contributions)
     * @param today    last day shown when there is no calendar
     */
    public String render(GithubContributionResponse calendar, WakaTimeSummaryResponse waka, LocalDate today,
            Options o) {
        return render(calendar, waka, today, o, false);
    }

    public String render(GithubContributionResponse calendar, WakaTimeSummaryResponse waka, LocalDate today,
            Options o, boolean reserveFootnote) {
        Map<LocalDate, Double> contributions = contributionsByDay(calendar);
        Map<LocalDate, Double> coded = secondsByDay(waka);
        LocalDate timeStart = today.minusDays(o.timeDays());
        coded.keySet().removeIf(date -> date.isBefore(timeStart) || date.isAfter(today));
        boolean timeGrid = o.metric() == Metric.TIME;
        Map<LocalDate, Double> values = timeGrid ? coded : contributions;
        LocalDate end = timeGrid || contributions.isEmpty() ? today
                : contributions.keySet().stream().max(LocalDate::compareTo).orElse(today);
        List<Cell> cells = grid(values, end);

        int pitch = o.cell() + o.gap();
        int gridWidth = WEEKS * pitch - o.gap();
        int gridHeight = DAYS * pitch - o.gap();
        int width = gridWidth + 2 * PAD;
        boolean wrapCaption = !o.hideCaption() && o.metric() == Metric.BOTH && gridWidth < COMBINED_CAPTION_MIN_WIDTH;
        int height = gridHeight + 2 * PAD + (o.hideCaption() ? 0 : CAPTION_HEIGHT);
        if (wrapCaption) {
            height += CAPTION_LINE_HEIGHT;
        }
        int captionY = height - 9;
        if (reserveFootnote) {
            height += CAPTION_LINE_HEIGHT;
        }
        double cycle = o.seconds();

        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append(fmt("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                + "role=\"img\" aria-label=\"Contribution grid\">", width, height, width, height));
        sb.append("<style>text{font:400 12px 'Segoe UI',Ubuntu,Sans-Serif;fill:#").append(o.text()).append('}');
        sb.append(switch (o.animation()) {
            case WAVE -> fmt(".a{animation:w %.2fs ease-in-out infinite}"
                    + "@keyframes w{0%%,100%%{opacity:1}50%%{opacity:.25}}", cycle);
            case FILL -> ".a{animation:f .4s ease-out both}@keyframes f{from{opacity:0}to{opacity:1}}";
            case PULSE -> fmt(".a{animation:p %.2fs ease-in-out infinite}"
                    + "@keyframes p{0%%,100%%{opacity:1}50%%{opacity:.35}}", cycle);
            default -> "";
        });
        sb.append("</style>");
        sb.append(fmt("<rect x=\".5\" y=\".5\" width=\"%d\" height=\"%d\" rx=\"6\" fill=\"#%s\" stroke=\"#%s\" "
                + "stroke-opacity=\"%d\"/>", width - 1, height - 1, o.bg(), o.border(), o.hideBorder() ? 0 : 1));
        sb.append(fmt("<g transform=\"translate(%d,%d)\">", PAD, PAD));

        int rx = Math.max(1, o.cell() / 5);
        int total = WEEKS * DAYS;
        for (Cell c : cells) {
            String fill = o.levels().get(c.level());
            sb.append(fmt("<rect x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" rx=\"%d\" fill=\"#%s\"",
                    c.col() * pitch, c.row() * pitch, o.cell(), o.cell(), rx, fill));
            double delay = switch (o.animation()) {
                case WAVE -> cycle * c.col() / WEEKS;
                case FILL -> cycle * (c.col() * DAYS + c.row()) / total;
                case PULSE -> c.level() > 0 ? cycle * (4 - c.level()) / 8 : -1;
                default -> -1;
            };
            if (delay >= 0) {
                sb.append(fmt(" class=\"a\" style=\"animation-delay:%.2fs\"/>", delay));
            } else if (o.animation() == Animation.SNAKE && c.level() > 0) {
                double eatenAt = Math.max(0.0001, SNAKE_MOVE_SHARE * snakeIndex(c.col(), c.row()) / (total - 1));
                sb.append(fmt("><animate attributeName=\"fill\" calcMode=\"discrete\" values=\"#%s;#%s\" "
                        + "keyTimes=\"0;%.4f\" dur=\"%.2fs\" repeatCount=\"indefinite\"/></rect>",
                        fill, o.levels().get(0), eatenAt, cycle));
            } else {
                sb.append("/>");
            }
        }
        if (o.animation() == Animation.SNAKE) {
            appendSnake(sb, o, pitch, cycle);
        }
        sb.append("</g>");
        if (!o.hideCaption()) {
            appendCaption(sb, o, cells, coded, captionY, gridWidth, wrapCaption);
        }
        return sb.append("</svg>").toString();
    }

    /** Position of a cell along the snake path: down the even columns, up the odd ones. */
    static int snakeIndex(int col, int row) {
        return col * DAYS + (col % 2 == 0 ? row : DAYS - 1 - row);
    }

    static String snakePath(int pitch, double offset) {
        StringBuilder d = new StringBuilder(fmt("M%.1f %.1f", offset, offset));
        double top = offset;
        double bottom = offset + (DAYS - 1) * pitch;
        for (int col = 0; col < WEEKS; col++) {
            d.append(fmt("V%.1f", col % 2 == 0 ? bottom : top));
            if (col < WEEKS - 1) {
                d.append(fmt("H%.1f", offset + (col + 1) * pitch));
            }
        }
        return d.toString();
    }

    private void appendSnake(StringBuilder sb, Options o, int pitch, double cycle) {
        double half = o.cell() / 2.0;
        String path = snakePath(pitch, half);
        double length = (double) (WEEKS * DAYS - 1) * pitch;
        double body = (double) o.snakeLength() * pitch;
        String timing = fmt("dur=\"%.2fs\" repeatCount=\"indefinite\" calcMode=\"linear\" keyTimes=\"0;%.2f;1\"",
                cycle, SNAKE_MOVE_SHARE);
        sb.append(fmt("<path d=\"%s\" fill=\"none\" stroke=\"#%s\" stroke-width=\"%.1f\" stroke-linecap=\"round\" "
                + "stroke-linejoin=\"round\" stroke-dasharray=\"%.1f %.1f\" stroke-dashoffset=\"%.1f\">",
                path, o.snake(), o.cell() * 0.6, body, length + body, body));
        sb.append(fmt("<animate attributeName=\"stroke-dashoffset\" values=\"%.1f;%.1f;%.1f\" %s/></path>",
                body, body - length, body - length, timing));
        sb.append(fmt("<rect x=\"%.1f\" y=\"%.1f\" width=\"%d\" height=\"%d\" rx=\"%.1f\" fill=\"#%s\">",
                -half, -half, o.cell(), o.cell(), half / 2, o.snake()));
        sb.append(fmt("<animateMotion path=\"%s\" keyPoints=\"0;1;1\" %s/></rect>", path, timing));
    }

    private void appendCaption(StringBuilder sb, Options o, List<Cell> cells, Map<LocalDate, Double> coded,
            int y, int gridWidth, boolean wrap) {
        long contributions = Math.round(cells.stream().mapToDouble(Cell::value).sum());
        String contributionsText = contributions + " contributions in the last year";
        String timeText = formatDuration(coded.values().stream().mapToDouble(Double::doubleValue).sum())
                + " coded in the last " + o.timeDays() + (o.timeDays() == 1 ? " day" : " days");
        if (wrap) {
            appendCaptionLine(sb, contributionsText, y - CAPTION_LINE_HEIGHT, gridWidth);
            appendCaptionLine(sb, timeText, y, gridWidth);
            return;
        }
        String text = switch (o.metric()) {
            case CONTRIBUTIONS -> contributionsText;
            case TIME -> timeText;
            case BOTH -> contributionsText + " &#183; " + timeText;
        };
        appendCaptionLine(sb, text, y, gridWidth);
        if (gridWidth < LEGEND_MIN_WIDTH) {
            return;
        }
        int right = PAD + gridWidth;
        int box = 10;
        int legendX = right - 34 - 5 * (box + 3) + 3;
        sb.append(fmt("<text x=\"%d\" y=\"%d\" text-anchor=\"end\">Less</text>", legendX - 4, y));
        for (int i = 0; i < 5; i++) {
            sb.append(fmt("<rect x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" rx=\"2\" fill=\"#%s\"/>",
                    legendX + i * (box + 3), y - box + 1, box, box, o.levels().get(i)));
        }
        sb.append(fmt("<text x=\"%d\" y=\"%d\" text-anchor=\"end\">More</text>", right, y));
    }

    private void appendCaptionLine(StringBuilder sb, String text, int y, int width) {
        sb.append(fmt("<text x=\"%d\" y=\"%d\"", PAD, y));
        if (BadgeTextMetrics.textWidth(text.replace("&#183;", "·")) > width) {
            sb.append(fmt(" textLength=\"%d\" lengthAdjust=\"spacingAndGlyphs\"", width));
        }
        sb.append('>').append(text).append("</text>");
    }

    /** Cells from the Sunday 52 weeks before the week of {@code end} up to {@code end}. */
    static List<Cell> grid(Map<LocalDate, Double> values, LocalDate end) {
        LocalDate start = end.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).minusWeeks(WEEKS - 1);
        double max = values.entrySet().stream()
                .filter(e -> !e.getKey().isBefore(start) && !e.getKey().isAfter(end))
                .mapToDouble(Map.Entry::getValue).max().orElse(0);
        List<Cell> cells = new java.util.ArrayList<>(WEEKS * DAYS);
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            double value = Math.max(0, values.getOrDefault(day, 0.0));
            int col = (int) (ChronoUnit.DAYS.between(start, day) / DAYS);
            cells.add(new Cell(col, day.getDayOfWeek().getValue() % DAYS, value, level(value, max)));
        }
        return cells;
    }

    static int level(double value, double max) {
        if (value <= 0 || max <= 0) {
            return 0;
        }
        return (int) Math.min(4, Math.max(1, Math.ceil(4 * value / max)));
    }

    static Map<LocalDate, Double> contributionsByDay(GithubContributionResponse response) {
        Map<LocalDate, Double> map = new HashMap<>();
        List<GithubContributionResponse.Week> weeks = response == null ? null : response.calendarWeeks();
        if (weeks == null) {
            return map;
        }
        for (var week : weeks) {
            if (week == null || week.contributionDays() == null) {
                continue;
            }
            for (var day : week.contributionDays()) {
                LocalDate date = parseDate(day.date());
                if (date != null) {
                    map.merge(date, (double) day.contributionCount(), Double::sum);
                }
            }
        }
        return map;
    }

    static Map<LocalDate, Double> secondsByDay(WakaTimeSummaryResponse response) {
        Map<LocalDate, Double> map = new HashMap<>();
        if (response == null || response.data() == null) {
            return map;
        }
        for (var summary : response.data()) {
            if (summary == null || summary.range() == null || summary.grandTotal() == null) {
                continue;
            }
            LocalDate date = parseDate(summary.range().date());
            if (date != null) {
                map.merge(date, summary.grandTotal().totalSeconds(), Double::sum);
            }
        }
        return map;
    }

    static String formatDuration(double seconds) {
        long minutes = Math.round(Math.max(0, seconds) / 60);
        return minutes / 60 + "h " + minutes % 60 + "m";
    }

    private static LocalDate parseDate(String raw) {
        try {
            return raw == null ? null : LocalDate.parse(raw.length() > 10 ? raw.substring(0, 10) : raw);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
