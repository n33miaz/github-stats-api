package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.GithubContributionResponse;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Renders how the contributions of the calendar spread over the seven weekdays, as petals around a ring or as bars,
 * with the share of each day and the strongest day named. The calendar only knows days, so the card does too.
 * Animated with CSS only; without animation support, or when the reader prefers reduced motion, the card is still and
 * complete.
 */
@Service
public class RhythmService {

    public static final int WIDTH = 600;
    public static final int HEIGHT = 260;
    public static final int MAX_BYTES = 60_000;
    public static final String DEFAULT_TITLE = "Weekday rhythm";

    static final int INNER_RADIUS = 18;

    private static final int DAYS = DayOfWeek.values().length;
    private static final int PAD = 25;
    private static final int TITLE_MAX_WIDTH = 350;
    private static final int EMPTY_LENGTH = 2;
    private static final int MIN_LENGTH = 4;
    private static final int CENTER_X = 140;
    private static final int CENTER_Y = 153;
    private static final int PETAL_LENGTH = 62;
    private static final int LABEL_RADIUS = INNER_RADIUS + PETAL_LENGTH + 20;
    private static final double PETAL_GAP_DEGREES = 5;
    private static final int LIST_X = 285;
    private static final int BAR_WIDTH = 42;
    private static final int BAR_BASE = 210;
    private static final int BAR_LENGTH = 76;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);

    public enum Layout {
        RADIAL, BARS;

        /** Unknown or missing names give {@link #RADIAL}. */
        public static Layout parse(String raw) {
            return raw != null && "bars".equalsIgnoreCase(raw.strip()) ? BARS : RADIAL;
        }
    }

    public enum Animation {
        DRAW, NONE;

        /** Unknown or missing names give {@link #DRAW}. */
        public static Animation parse(String raw) {
            return raw != null && "none".equalsIgnoreCase(raw.strip()) ? NONE : DRAW;
        }
    }

    /**
     * Rendering options; colours are hex without '#', already validated.
     *
     * @param seconds   time until the last day is fully drawn
     * @param weekStart first day of the chart
     * @param best      colour of the strongest day
     */
    public record Options(Layout layout, Animation animation, double seconds, DayOfWeek weekStart, String title,
            String bg, String titleColor, String text, String bar, String best, String border, boolean hideBorder) {
    }

    /**
     * @param strongest null without contributions; ties go to the earliest day from Monday
     * @param from      first calendar day counted, null for an empty calendar
     */
    record Summary(Map<DayOfWeek, Long> counts, long total, DayOfWeek strongest, LocalDate from, LocalDate to) {

        long count(DayOfWeek day) {
            return counts.getOrDefault(day, 0L);
        }
    }

    /** @param end last day counted */
    public String render(GithubContributionResponse calendar, LocalDate end, Options o) {
        Summary s = summarize(ContribService.contributionsByDay(calendar), end);
        String title = SvgText.escapeHtml(fitTitle(o.title()));
        boolean empty = s.strongest() == null;
        String strongestShare = empty ? "" : SvgText.escapeHtml(share(s.count(s.strongest()), s.total()));

        StringBuilder sb = open(o, title + (empty ? ": no contributions"
                : ": strongest day " + name(s.strongest(), TextStyle.FULL) + ", " + strongestShare));
        sb.append(fmt("<text x=\"%d\" y=\"38\" class=\"h\">%s</text>", PAD, title));
        if (s.from() != null) {
            String from = DATE.format(s.from());
            sb.append(fmt("<text x=\"%d\" y=\"37\" text-anchor=\"end\" class=\"s\">%s</text>", WIDTH - PAD,
                    s.from().equals(s.to()) ? from : from + " - " + DATE.format(s.to())));
        }

        int statsX = o.layout() == Layout.RADIAL ? LIST_X : PAD;
        appendStat(sb, statsX, "Strongest day", empty ? "-" : name(s.strongest(), TextStyle.FULL),
                empty ? "" : strongestShare + " of contributions");
        appendStat(sb, statsX + 180, "Total", YearService.number(s.total()),
                s.total() == 1 ? "contribution" : "contributions");

        if (o.layout() == Layout.RADIAL) {
            appendPetals(sb, s, o);
        } else {
            appendBars(sb, s, o);
        }
        return sb.append("</svg>").toString();
    }

    /** Still card with a single message, for requests that name no user. */
    public String renderNotice(String message, Options o) {
        String text = SvgText.escapeHtml(message);
        return open(o, text)
                .append(fmt("<text x=\"%d\" y=\"%d\" text-anchor=\"middle\" class=\"v\">%s</text></svg>",
                        WIDTH / 2, HEIGHT / 2, text))
                .toString();
    }

    static Summary summarize(Map<LocalDate, Double> days, LocalDate end) {
        Map<DayOfWeek, Long> counts = new EnumMap<>(DayOfWeek.class);
        long total = 0;
        LocalDate from = null;
        LocalDate to = null;
        for (Map.Entry<LocalDate, Double> entry : days.entrySet()) {
            LocalDate day = entry.getKey();
            if (day.isAfter(end)) {
                continue;
            }
            long count = Math.max(0, entry.getValue().longValue());
            counts.merge(day.getDayOfWeek(), count, Long::sum);
            total += count;
            from = from == null || day.isBefore(from) ? day : from;
            to = to == null || day.isAfter(to) ? day : to;
        }
        DayOfWeek strongest = null;
        for (DayOfWeek day : DayOfWeek.values()) {
            long count = counts.getOrDefault(day, 0L);
            if (count > 0 && (strongest == null || count > counts.get(strongest))) {
                strongest = day;
            }
        }
        return new Summary(counts, total, strongest, from, to);
    }

    /** At most one decimal; a part never reads as nothing or as the whole. */
    static String share(long count, long total) {
        if (count <= 0 || total <= 0) {
            return "0%";
        }
        double percent = 100.0 * count / total;
        if (percent < 0.1) {
            return "<0.1%";
        }
        if (count < total && percent > 99.9) {
            return ">99.9%";
        }
        String text = fmt("%.1f", percent);
        return (text.endsWith(".0") ? text.substring(0, text.length() - 2) : text) + "%";
    }

    private static StringBuilder open(Options o, String label) {
        StringBuilder sb = new StringBuilder(8 * 1024);
        sb.append(fmt("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                + "role=\"img\" aria-label=\"%s\">", WIDTH, HEIGHT, WIDTH, HEIGHT, label));
        sb.append(fmt("<style>text{font-family:'Segoe UI',Ubuntu,Sans-Serif;fill:#%s}"
                + ".h{font-size:18px;font-weight:600;fill:#%s}.v{font-size:18px;font-weight:700}"
                + ".s{font-size:12px}.n{font-size:11px}.t{font-weight:700}.b{stroke-width:2;stroke-linejoin:round}",
                o.text(), o.titleColor()));
        if (o.animation() == Animation.DRAW) {
            // each shape has a path length of 1: its outline is drawn first, then it fills
            sb.append(fmt(".b{animation:draw %.2fs ease-out both}.c{animation:show %.2fs ease-out both}"
                    + "@keyframes draw{from{stroke-dasharray:1;stroke-dashoffset:1;fill-opacity:0}"
                    + "60%%{stroke-dasharray:1;stroke-dashoffset:0;fill-opacity:0}"
                    + "to{stroke-dasharray:1;stroke-dashoffset:0;fill-opacity:1}}"
                    + "@keyframes show{from{opacity:0}to{opacity:1}}"
                    + "@media (prefers-reduced-motion:reduce){.b,.c{animation:none}}",
                    drawSeconds(o), drawSeconds(o)));
        }
        // CardStyleFilter restyles the surface when the rect is written in this order
        return sb.append(fmt("</style><rect x=\"0.5\" y=\"0.5\" rx=\"10\" height=\"%d\" width=\"%d\" fill=\"#%s\" "
                + "stroke=\"#%s\" stroke-opacity=\"%d\"/>", HEIGHT - 1, WIDTH - 1, o.bg(), o.border(),
                o.hideBorder() ? 0 : 1));
    }

    private static void appendStat(StringBuilder sb, int x, String label, String value, String detail) {
        sb.append(fmt("<text x=\"%d\" y=\"66\" class=\"s\">%s</text><text x=\"%d\" y=\"88\" class=\"v\">%s</text>",
                x, label, x, value));
        if (!detail.isEmpty()) {
            sb.append(fmt("<text x=\"%d\" y=\"105\" class=\"n\">%s</text>", x, detail));
        }
    }

    private static void appendPetals(StringBuilder sb, Summary s, Options o) {
        for (int length : new int[] { PETAL_LENGTH / 2, PETAL_LENGTH }) {
            sb.append(fmt("<circle cx=\"%d\" cy=\"%d\" r=\"%d\" fill=\"none\" stroke=\"#%s\" "
                    + "stroke-opacity=\"0.2\"/>", CENTER_X, CENTER_Y, INNER_RADIUS + length, o.text()));
        }
        double slice = 360.0 / DAYS;
        double half = (slice - PETAL_GAP_DEGREES) / 2;
        for (int i = 0; i < DAYS; i++) {
            DayOfWeek day = o.weekStart().plus(i);
            double middle = i * slice;
            double outer = INNER_RADIUS + length(s, day, PETAL_LENGTH);
            appendShape(sb, s, o, i, fmt("M%sL%sA%.1f %.1f 0 0 1 %sL%sA%d %d 0 0 0 %sZ",
                    point(INNER_RADIUS, middle - half), point(outer, middle - half), outer, outer,
                    point(outer, middle + half), point(INNER_RADIUS, middle + half), INNER_RADIUS, INNER_RADIUS,
                    point(INNER_RADIUS, middle - half)));
            double angle = Math.toRadians(middle);
            appendText(sb, "", CENTER_X + LABEL_RADIUS * Math.sin(angle),
                    CENTER_Y + 4 - LABEL_RADIUS * Math.cos(angle), "middle", emphasis(s, day), "",
                    name(day, TextStyle.SHORT));

            int y = 131 + i * 18;
            String delay = delay(o, i);
            appendText(sb, "", LIST_X, y, "start", emphasis(s, day), "", name(day, TextStyle.FULL));
            appendText(sb, " c", LIST_X + 200, y, "end", emphasis(s, day), delay, YearService.number(s.count(day)));
            appendText(sb, " c", WIDTH - PAD, y, "end", emphasis(s, day), delay, share(s.count(day), s.total()));
        }
    }

    private static void appendBars(StringBuilder sb, Summary s, Options o) {
        double pitch = (WIDTH - 2.0 * PAD) / DAYS;
        for (int i = 0; i < DAYS; i++) {
            DayOfWeek day = o.weekStart().plus(i);
            double center = PAD + pitch * (i + 0.5);
            double top = BAR_BASE - length(s, day, BAR_LENGTH);
            appendShape(sb, s, o, i, fmt("M%.1f %d.0V%.1fH%.1fV%d.0Z", center - BAR_WIDTH / 2.0, BAR_BASE, top,
                    center + BAR_WIDTH / 2.0, BAR_BASE));
            String delay = delay(o, i);
            appendText(sb, " c", center, top - 6, "middle", emphasis(s, day), delay, share(s.count(day), s.total()));
            appendText(sb, "", center, BAR_BASE + 17, "middle", emphasis(s, day), "", name(day, TextStyle.SHORT));
            appendText(sb, " c", center, BAR_BASE + 32, "middle", "", delay, YearService.number(s.count(day)));
        }
    }

    private static void appendShape(StringBuilder sb, Summary s, Options o, int index, String path) {
        DayOfWeek day = o.weekStart().plus(index);
        String color = day == s.strongest() ? o.best() : o.bar();
        sb.append(fmt("<path class=\"b\" d=\"%s\" fill=\"#%s\" stroke=\"#%s\"%s%s%s/>", path, color, color,
                s.count(day) == 0 ? " opacity=\"0.35\"" : "",
                o.animation() == Animation.DRAW ? " pathLength=\"1\"" : "", delay(o, index)));
    }

    private static void appendText(StringBuilder sb, String motionClass, double x, double y, String anchor,
            String emphasis, String delay, String text) {
        sb.append(fmt("<text class=\"n%s%s\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"%s\"%s>%s</text>", motionClass,
                emphasis, x, y, anchor, delay, SvgText.escapeHtml(text)));
    }

    /** An empty day keeps a faint mark, any contribution shows a little more than that. */
    private static double length(Summary s, DayOfWeek day, int max) {
        long count = s.count(day);
        return count == 0 ? EMPTY_LENGTH : Math.max(MIN_LENGTH, (double) max * count / s.count(s.strongest()));
    }

    private static String emphasis(Summary s, DayOfWeek day) {
        return day == s.strongest() ? " t" : "";
    }

    private static String delay(Options o, int index) {
        return o.animation() == Animation.NONE ? ""
                : fmt(" style=\"animation-delay:%.2fs\"", index * (o.seconds() - drawSeconds(o)) / (DAYS - 1));
    }

    private static double drawSeconds(Options o) {
        return o.seconds() * 0.4;
    }

    /** Point at the given distance from the centre, clockwise from the top. */
    private static String point(double radius, double degrees) {
        double angle = Math.toRadians(degrees);
        return fmt("%.1f %.1f", CENTER_X + radius * Math.sin(angle), CENTER_Y - radius * Math.cos(angle));
    }

    private static String name(DayOfWeek day, TextStyle style) {
        return day.getDisplayName(style, Locale.ENGLISH);
    }

    /** Whole characters of the title that fit beside the period, counting non-Latin ones as full width. */
    private static String fitTitle(String raw) {
        String title = SvgText.stripInvalidXml(raw == null ? "" : raw).strip();
        if (title.isEmpty()) {
            return DEFAULT_TITLE;
        }
        int width = 0;
        for (int i = 0; i < title.length(); i += Character.charCount(title.codePointAt(i))) {
            width += title.codePointAt(i) < 0x500 ? 12 : 20;
            if (width > TITLE_MAX_WIDTH) {
                return title.substring(0, i).stripTrailing() + "...";
            }
        }
        return title;
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
