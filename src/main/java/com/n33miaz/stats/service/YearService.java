package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.GithubContributionResponse;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Renders the last {@value #MONTHS} calendar months of contributions, the current month included, as a summary card:
 * total, best month, best weekday, longest streak and one bar per month. Animated with CSS only; without animation
 * support, or when the reader prefers reduced motion, the card is still and complete.
 */
@Service
public class YearService {

    public static final int MONTHS = 12;
    public static final int WIDTH = 600;
    public static final int HEIGHT = 260;
    public static final int MAX_BYTES = 60_000;
    public static final String DEFAULT_TITLE = "Year in review";

    private static final int PAD = 25;
    private static final int COLUMN = (WIDTH - 2 * PAD) / 4;
    private static final int BAR_WIDTH = 30;
    private static final int BAR_BASE = 226;
    private static final int BAR_MAX_HEIGHT = 84;
    private static final int TITLE_MAX_WIDTH = 380;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH);

    public enum Animation {
        GROW, NONE;

        /** Unknown or missing names give {@link #GROW}. */
        public static Animation parse(String raw) {
            return raw != null && "none".equalsIgnoreCase(raw.strip()) ? NONE : GROW;
        }
    }

    /**
     * Rendering options; colours are hex without '#', already validated.
     *
     * @param seconds time until the last bar is fully grown
     * @param best    colour of the best month's bar
     */
    public record Options(Animation animation, double seconds, String title, String bg, String titleColor, String text,
            String bar, String best, String border, boolean hideBorder) {
    }

    record MonthTotal(YearMonth month, long count) {
    }

    /** Ties go to the earliest month, weekday (from Monday) and streak; without contributions they are null. */
    record Summary(List<MonthTotal> months, long total, MonthTotal bestMonth, DayOfWeek bestWeekday,
            long bestWeekdayCount, int streak, LocalDate streakStart, LocalDate streakEnd) {
    }

    /** @param end last day counted; the card covers its month and the 11 months before it */
    public String render(GithubContributionResponse calendar, LocalDate end, Options o) {
        Summary s = summarize(ContribService.contributionsByDay(calendar), end);
        String title = SvgText.escapeHtml(fitTitle(o.title()));

        StringBuilder sb = open(o, title + ": " + count(s.total()));
        sb.append(fmt("<text x=\"%d\" y=\"38\" class=\"h\">%s</text>", PAD, title));
        sb.append(fmt("<text x=\"%d\" y=\"37\" text-anchor=\"end\" class=\"s\">%s - %s</text>", WIDTH - PAD,
                MONTH.format(s.months().getFirst().month()), MONTH.format(s.months().getLast().month())));

        boolean empty = s.total() == 0;
        appendStat(sb, 0, "Total", number(s.total()), s.total() == 1 ? "contribution" : "contributions");
        appendStat(sb, 1, "Best month", empty ? "-" : MONTH.format(s.bestMonth().month()),
                empty ? "" : count(s.bestMonth().count()));
        appendStat(sb, 2, "Best weekday",
                empty ? "-" : s.bestWeekday().getDisplayName(TextStyle.FULL, Locale.ENGLISH),
                empty ? "" : count(s.bestWeekdayCount()));
        appendStat(sb, 3, "Longest streak", s.streak() + (s.streak() == 1 ? " day" : " days"), streakRange(s));

        appendBars(sb, s, o);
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
        YearMonth last = YearMonth.from(end);
        long[] byMonth = new long[MONTHS];
        long[] byWeekday = new long[DayOfWeek.values().length];
        long total = 0;
        int run = 0;
        int streak = 0;
        LocalDate streakEnd = null;
        for (LocalDate day = last.minusMonths(MONTHS - 1).atDay(1); !day.isAfter(end); day = day.plusDays(1)) {
            long count = Math.max(0, days.getOrDefault(day, 0.0).longValue());
            total += count;
            byMonth[MONTHS - 1 - (int) ChronoUnit.MONTHS.between(YearMonth.from(day), last)] += count;
            byWeekday[day.getDayOfWeek().ordinal()] += count;
            run = count > 0 ? run + 1 : 0;
            if (run > streak) {
                streak = run;
                streakEnd = day;
            }
        }
        List<MonthTotal> months = new ArrayList<>(MONTHS);
        for (int i = 0; i < MONTHS; i++) {
            months.add(new MonthTotal(last.minusMonths(MONTHS - 1 - i), byMonth[i]));
        }
        if (total == 0) {
            return new Summary(List.copyOf(months), 0, null, null, 0, 0, null, null);
        }
        int weekday = indexOfMax(byWeekday);
        return new Summary(List.copyOf(months), total, months.get(indexOfMax(byMonth)), DayOfWeek.of(weekday + 1),
                byWeekday[weekday], streak, streakEnd.minusDays(streak - 1), streakEnd);
    }

    private static int indexOfMax(long[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] > values[best]) {
                best = i;
            }
        }
        return best;
    }

    private static StringBuilder open(Options o, String label) {
        StringBuilder sb = new StringBuilder(8 * 1024);
        sb.append(fmt("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                + "role=\"img\" aria-label=\"%s\">", WIDTH, HEIGHT, WIDTH, HEIGHT, label));
        sb.append(fmt("<style>text{font-family:'Segoe UI',Ubuntu,Sans-Serif;fill:#%s}"
                + ".h{font-size:18px;font-weight:600;fill:#%s}.v{font-size:18px;font-weight:700}"
                + ".s{font-size:12px}.n{font-size:11px}", o.text(), o.titleColor()));
        if (o.animation() == Animation.GROW) {
            sb.append(fmt(".b{transform-box:fill-box;transform-origin:50%% 100%%;animation:grow %.2fs ease-out both}"
                    + ".c{animation:show %.2fs ease-out both}"
                    + "@keyframes grow{from{transform:scaleY(0)}to{transform:scaleY(1)}}"
                    + "@keyframes show{from{opacity:0}to{opacity:1}}"
                    + "@media (prefers-reduced-motion:reduce){.b,.c{animation:none}}",
                    growSeconds(o), growSeconds(o)));
        }
        // CardStyleFilter restyles the surface when the rect is written in this order
        return sb.append(fmt("</style><rect x=\"0.5\" y=\"0.5\" rx=\"10\" height=\"%d\" width=\"%d\" fill=\"#%s\" "
                + "stroke=\"#%s\" stroke-opacity=\"%d\"/>", HEIGHT - 1, WIDTH - 1, o.bg(), o.border(),
                o.hideBorder() ? 0 : 1));
    }

    private static void appendStat(StringBuilder sb, int column, String label, String value, String detail) {
        int x = PAD + column * COLUMN;
        sb.append(fmt("<text x=\"%d\" y=\"66\" class=\"s\">%s</text><text x=\"%d\" y=\"88\" class=\"v\">%s</text>",
                x, label, x, value));
        if (!detail.isEmpty()) {
            sb.append(fmt("<text x=\"%d\" y=\"105\" class=\"n\">%s</text>", x, detail));
        }
    }

    private static void appendBars(StringBuilder sb, Summary s, Options o) {
        long max = s.bestMonth() == null ? 0 : s.bestMonth().count();
        double pitch = (WIDTH - 2.0 * PAD) / MONTHS;
        double step = (o.seconds() - growSeconds(o)) / (MONTHS - 1);
        for (int i = 0; i < MONTHS; i++) {
            MonthTotal m = s.months().get(i);
            double center = PAD + pitch * (i + 0.5);
            // an empty month keeps a faint 2px mark, any contribution shows at least 4px
            double height = m.count() == 0 ? 2 : Math.max(4, (double) BAR_MAX_HEIGHT * m.count() / max);
            String delay = o.animation() == Animation.GROW ? fmt(" style=\"animation-delay:%.2fs\"", i * step) : "";
            sb.append(fmt("<rect class=\"b\" x=\"%.1f\" y=\"%.1f\" width=\"%d\" height=\"%.1f\" rx=\"%d\" "
                    + "fill=\"#%s\"%s%s/>", center - BAR_WIDTH / 2.0, BAR_BASE - height, BAR_WIDTH, height,
                    height < 8 ? 1 : 4, m.equals(s.bestMonth()) ? o.best() : o.bar(),
                    m.count() == 0 ? " fill-opacity=\"0.35\"" : "", delay));
            if (m.count() > 0) {
                sb.append(fmt("<text class=\"n c\" x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\"%s>%s</text>",
                        center, BAR_BASE - height - 5, delay, compact(m.count())));
            }
            sb.append(fmt("<text class=\"n\" x=\"%.1f\" y=\"%d\" text-anchor=\"middle\">%s</text>", center,
                    BAR_BASE + 17, m.month().getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH)));
        }
    }

    private static double growSeconds(Options o) {
        return o.seconds() / 4;
    }

    private static String streakRange(Summary s) {
        if (s.streak() == 0) {
            return "";
        }
        String start = DAY.format(s.streakStart());
        return s.streak() == 1 ? start : start + " - " + DAY.format(s.streakEnd());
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

    private static String count(long value) {
        return number(value) + (value == 1 ? " contribution" : " contributions");
    }

    /** Every digit below a million, otherwise short. */
    static String number(long value) {
        return value < 1_000_000 ? fmt("%,d", value) : compact(value);
    }

    /** At most one decimal and a unit: 999, 1.2k, 3M. */
    static String compact(long value) {
        if (value < 1000) {
            return Long.toString(value);
        }
        String[] units = { "k", "M", "B", "T" };
        double scaled = value / 1000.0;
        int unit = 0;
        while (scaled >= 999.95 && unit < units.length - 1) {
            scaled /= 1000;
            unit++;
        }
        String text = fmt("%.1f", scaled);
        return (text.endsWith(".0") ? text.substring(0, text.length() - 2) : text) + units[unit];
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
