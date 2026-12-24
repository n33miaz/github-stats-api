package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.GithubResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * Renders one repository as a card: name, description, main language, stars and forks over a decorative line that
 * draws itself. The line is derived from the repository name, so a repository always keeps the same one. Animated with
 * CSS only; without animation support, or when the reader prefers reduced motion, the card is still and complete.
 */
@Service
public class RepoCardService {

    public static final int WIDTH = 480;
    public static final int HEIGHT = 150;
    public static final int MAX_BYTES = 60_000;

    private static final int PAD = 25;
    private static final int TEXT_WIDTH = WIDTH - 2 * PAD;
    private static final int TITLE_SIZE = 18;
    private static final int TEXT_SIZE = 13;
    private static final int DESCRIPTION_LINES = 2;
    private static final int LANGUAGE_MAX_WIDTH = 170;
    private static final int LINE_SEGMENTS = 6;
    private static final int LINE_MIDDLE = 82;
    private static final String ELLIPSIS = "...";
    private static final Pattern HEX_COLOR = Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})");
    private static final String STAR = "M8 .25a.75.75 0 01.673.418l1.882 3.815 4.21.612a.75.75 0 01.416 1.279l-3.046 "
            + "2.97.719 4.192a.75.75 0 01-1.088.791L8 12.347l-3.766 1.98a.75.75 0 01-1.088-.79l.72-4.194L.818 6.374a"
            + ".75.75 0 01.416-1.28l4.21-.611L7.327.668A.75.75 0 018 .25z";
    private static final String FORK = "M5 5.372v.878c0 .414.336.75.75.75h4.5a.75.75 0 00.75-.75v-.878a2.25 2.25 0 "
            + "111.5 0v.878a2.25 2.25 0 01-2.25 2.25h-1.5v2.128a2.251 2.251 0 11-1.5 0V8.5h-1.5A2.25 2.25 0 013.5 "
            + "6.25v-.878a2.25 2.25 0 111.5 0zM5 3.25a.75.75 0 10-1.5 0 .75.75 0 001.5 0zm6.75.75a.75.75 0 100-1.5."
            + "75.75 0 000 1.5zM8.75 12.75a.75.75 0 10-1.5 0 .75.75 0 001.5 0z";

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
     * @param seconds time until the line is complete
     */
    public record Options(Animation animation, double seconds, String bg, String title, String text, String line,
            String border, boolean hideBorder) {
    }

    public String render(GithubResponse.Repository repository, Options o) {
        String name = clean(repository.name());
        int stars = Math.max(0, repository.stargazerCount());
        int forks = Math.max(0, repository.forkCount());

        String label = (name.isEmpty() ? "" : name + ": ") + stars + (stars == 1 ? " star, " : " stars, ")
                + forks + (forks == 1 ? " fork" : " forks");
        StringBuilder sb = open(o, label, o.animation() == Animation.DRAW);
        appendLine(sb, name, o);
        sb.append(fmt("<text x=\"%d\" y=\"40\" class=\"h\">%s</text>", PAD,
                SvgText.escapeHtml(fit(name, TITLE_SIZE, TEXT_WIDTH))));
        List<String> description = wrap(clean(repository.description()));
        for (int i = 0; i < description.size(); i++) {
            sb.append(fmt("<text x=\"%d\" y=\"%d\" class=\"d\">%s</text>", PAD, 66 + 19 * i,
                    SvgText.escapeHtml(description.get(i))));
        }

        double x = appendLanguage(sb, repository.primaryLanguage(), o);
        x = appendCount(sb, x, STAR, stars, o);
        appendCount(sb, x, FORK, forks, o);
        return sb.append("</svg>").toString();
    }

    /** Still card with a single message, for requests without a repository to show. */
    public String renderNotice(String message, Options o) {
        return open(o, message, false)
                .append(fmt("<text x=\"%d\" y=\"%d\" text-anchor=\"middle\" class=\"n\">%s</text></svg>", WIDTH / 2,
                        HEIGHT / 2 + 5, SvgText.escapeHtml(message)))
                .toString();
    }

    private static StringBuilder open(Options o, String label, boolean animated) {
        StringBuilder sb = new StringBuilder(4 * 1024);
        sb.append(fmt("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                + "role=\"img\" aria-label=\"%s\">", WIDTH, HEIGHT, WIDTH, HEIGHT, SvgText.escapeHtml(label)));
        sb.append(fmt("<style>text{font-family:'Segoe UI',Ubuntu,Sans-Serif;font-size:%dpx;fill:#%s}"
                + ".h{font-size:%dpx;font-weight:600;fill:#%s}.n{font-weight:600}", TEXT_SIZE, o.text(), TITLE_SIZE,
                o.title()));
        if (animated) {
            sb.append(fmt(".l{stroke-dasharray:1;animation:draw %.2fs ease-in-out both}"
                    + "@keyframes draw{from{stroke-dashoffset:1}to{stroke-dashoffset:0}}"
                    + "@media (prefers-reduced-motion:reduce){.l{animation:none;stroke-dasharray:none}}",
                    o.seconds()));
        }
        // CardStyleFilter restyles the surface when the rect is written in this order
        return sb.append(fmt("</style><rect x=\"0.5\" y=\"0.5\" rx=\"10\" height=\"%d\" width=\"%d\" fill=\"#%s\" "
                + "stroke=\"#%s\" stroke-opacity=\"%d\"/>", HEIGHT - 1, WIDTH - 1, o.bg(), o.border(),
                o.hideBorder() ? 0 : 1));
    }

    /** The same curve twice: a wide faint stroke as glow and a thin one on top, both faint enough to read over. */
    private static void appendLine(StringBuilder sb, String name, Options o) {
        String curve = curve(name);
        sb.append(fmt("<defs><linearGradient id=\"line\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" "
                + "x2=\"%d\" y2=\"0\"><stop offset=\"0\" stop-color=\"#%s\"/><stop offset=\"1\" stop-color=\"#%s\"/>"
                + "</linearGradient></defs>", WIDTH, o.line(), o.title()));
        for (String stroke : List.of("stroke-width=\"12\" stroke-opacity=\"0.1\"",
                "stroke-width=\"2\" stroke-opacity=\"0.45\"")) {
            sb.append(fmt("<path class=\"l\" pathLength=\"1\" fill=\"none\" stroke=\"url(#line)\" %s d=\"%s\"/>",
                    stroke, curve));
        }
    }

    /** Smooth wave across the card whose heights depend only on the name. */
    private static String curve(String name) {
        Random random = new Random(name.toLowerCase(Locale.ROOT).hashCode());
        int direction = random.nextBoolean() ? 1 : -1;
        double step = (WIDTH - 2.0) / LINE_SEGMENTS;
        double x = 1;
        double y = LINE_MIDDLE;
        StringBuilder d = new StringBuilder(fmt("M%.1f %.1f", x, y));
        for (int i = 0; i < LINE_SEGMENTS; i++) {
            double nextX = x + step;
            double nextY = LINE_MIDDLE + direction * (12 + random.nextInt(35));
            d.append(fmt("C%.1f %.1f %.1f %.1f %.1f %.1f", x + step / 2, y, nextX - step / 2, nextY, nextX, nextY));
            x = nextX;
            y = nextY;
            direction = -direction;
        }
        return d.toString();
    }

    private static double appendLanguage(StringBuilder sb, GithubResponse.PrimaryLanguage language, Options o) {
        String name = language == null ? "" : fit(clean(language.name()), TEXT_SIZE, LANGUAGE_MAX_WIDTH);
        if (name.isEmpty()) {
            return PAD;
        }
        String color = language.color() != null && HEX_COLOR.matcher(language.color()).matches() ? language.color()
                : "#" + o.line();
        sb.append(fmt("<circle cx=\"%d\" cy=\"121\" r=\"5\" fill=\"%s\"/><text x=\"%d\" y=\"126\">%s</text>",
                PAD + 5, color, PAD + 16, SvgText.escapeHtml(name)));
        return PAD + 16 + width(name, TEXT_SIZE) + 18;
    }

    private static double appendCount(StringBuilder sb, double x, String icon, int value, Options o) {
        String text = YearService.compact(value);
        sb.append(fmt("<path transform=\"translate(%.1f 113)\" fill=\"#%s\" d=\"%s\"/>", x, o.text(), icon));
        sb.append(fmt("<text x=\"%.1f\" y=\"126\">%s</text>", x + 21, text));
        return x + 21 + width(text, TEXT_SIZE) + 18;
    }

    /** Valid XML characters on one line; empty for null. */
    private static String clean(String raw) {
        return raw == null ? "" : SvgText.stripInvalidXml(raw).replaceAll("\\s+", " ").strip();
    }

    /** Breaks between words when possible; text that does not fit the last line is shortened. */
    private static List<String> wrap(String text) {
        List<String> lines = new ArrayList<>(DESCRIPTION_LINES);
        String rest = text;
        while (!rest.isEmpty() && lines.size() < DESCRIPTION_LINES - 1) {
            int end = fitting(rest, TEXT_SIZE, TEXT_WIDTH);
            if (end < rest.length()) {
                int space = rest.lastIndexOf(' ', end);
                end = space > 0 ? space : end;
            }
            lines.add(rest.substring(0, end));
            rest = rest.substring(end).strip();
        }
        if (!rest.isEmpty()) {
            lines.add(fit(rest, TEXT_SIZE, TEXT_WIDTH));
        }
        return lines;
    }

    private static String fit(String text, int size, double maxWidth) {
        if (fitting(text, size, maxWidth) == text.length()) {
            return text;
        }
        int end = fitting(text, size, maxWidth - width(ELLIPSIS, size));
        return text.substring(0, end).stripTrailing() + ELLIPSIS;
    }

    /** Length of the longest prefix of whole characters that fits. */
    private static int fitting(String text, int size, double maxWidth) {
        double width = 0;
        int i = 0;
        while (i < text.length()) {
            int c = text.codePointAt(i);
            width += size * em(c);
            if (width > maxWidth) {
                break;
            }
            i += Character.charCount(c);
        }
        return i;
    }

    private static double width(String text, int size) {
        return text.codePoints().mapToDouble(c -> size * em(c)).sum();
    }

    /** Estimated advance relative to the font size, counting non-Latin characters as full width. */
    private static double em(int c) {
        if (c >= 0x500) {
            return 1.1;
        }
        if ("mwMW@%".indexOf(c) >= 0) {
            return 0.92;
        }
        if (" .,:;|!'()ijlftr-".indexOf(c) >= 0) {
            return 0.36;
        }
        return Character.isUpperCase(c) ? 0.68 : 0.57;
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
