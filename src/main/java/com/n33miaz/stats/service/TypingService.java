package com.n33miaz.stats.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.n33miaz.stats.theme.Themes;

@Service
public class TypingService {

    public static final String DEFAULT_LINE = "Hello";
    public static final String DEFAULT_COLOR = "2f80ed";
    public static final int DEFAULT_SIZE = 20;
    public static final int DEFAULT_WIDTH = 500;
    public static final int MAX_LINES = 10;
    public static final int MAX_LINE_LENGTH = 100;
    static final int MIN_SIZE = 8;
    static final int MAX_SIZE = 64;
    static final int MIN_WIDTH = 100;
    static final int MAX_WIDTH = 1200;
    static final int MIN_HEIGHT = 20;
    static final int MAX_HEIGHT = 200;
    static final int MIN_WEIGHT = 400;
    static final int MAX_WEIGHT = 900;
    static final double MIN_SPEED = 0.25;
    static final double MAX_SPEED = 4;
    static final double MIN_PAUSE = 0.1;
    static final double MAX_PAUSE = 5;

    private static final double CHAR_RATIO = 0.6;
    private static final double TYPE_SECONDS_PER_CHAR = 0.08;
    private static final double DELETE_SECONDS_PER_CHAR = 0.04;
    private static final double HOLD_SECONDS = 1.5;
    private static final double PAUSE_SECONDS = 0.4;
    private static final double FADE_SECONDS = 0.5;
    private static final double SLIDE_SECONDS = 0.5;
    private static final double BLINK_CLEAR_SECONDS = 0.05;
    private static final Pattern HEX = Pattern.compile("^#?([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$");

    public List<String> parseLines(String raw) {
        List<String> lines = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(";")) {
                String line = sanitize(part).strip();
                if (line.isEmpty()) {
                    continue;
                }
                lines.add(truncate(line, MAX_LINE_LENGTH));
                if (lines.size() == MAX_LINES) {
                    break;
                }
            }
        }
        if (lines.isEmpty()) {
            lines.add(DEFAULT_LINE);
        }
        return lines;
    }

    /** Raw request values; every field is optional and validated by the service. */
    public record Options(String color, Integer size, Integer width, String theme, String animation,
            String cursor, String cursorColor, String center, String vCenter, String height,
            String pause, String speed, String repeat, String font, String weight) {

        public static Options basic(String color, Integer size, Integer width) {
            return new Options(color, size, width, null, null, null, null, null, null, null, null, null, null,
                    null, null);
        }
    }

    enum Animation {
        TYPE("type"), FADE("fade"), SLIDE("slide"), ERASE_LEFT("erase-left"), BLINK("blink");

        final String key;

        Animation(String key) {
            this.key = key;
        }

        static Animation parse(String raw) {
            if (raw != null) {
                String v = raw.strip().toLowerCase(Locale.ROOT);
                for (Animation a : values()) {
                    if (a.key.equals(v)) {
                        return a;
                    }
                }
            }
            return TYPE;
        }

        boolean clipped() {
            return this == TYPE || this == ERASE_LEFT || this == BLINK;
        }
    }

    enum CursorStyle {
        NONE, BAR, UNDERSCORE, BLOCK;

        static CursorStyle parse(String raw, CursorStyle fallback) {
            if (raw != null) {
                String v = raw.strip().toUpperCase(Locale.ROOT);
                for (CursorStyle c : values()) {
                    if (c.name().equals(v)) {
                        return c;
                    }
                }
            }
            return fallback;
        }
    }

    enum Font {
        COURIER("courier", "'Courier New', Courier, monospace", CHAR_RATIO, false),
        MONOSPACE("monospace", "'DejaVu Sans Mono', Menlo, Consolas, monospace", CHAR_RATIO, false),
        SANS("sans-serif", "'Segoe UI', Ubuntu, Arial, sans-serif", 0.62, true),
        SERIF("serif", "Georgia, 'Times New Roman', serif", 0.62, true);

        final String key;
        final String stack;
        final double ratio;
        final boolean proportional;

        Font(String key, String stack, double ratio, boolean proportional) {
            this.key = key;
            this.stack = stack;
            this.ratio = ratio;
            this.proportional = proportional;
        }

        static Font parse(String raw) {
            if (raw != null) {
                String v = raw.strip().toLowerCase(Locale.ROOT);
                for (Font f : values()) {
                    if (f.key.equals(v)) {
                        return f;
                    }
                }
            }
            return COURIER;
        }
    }

    /** Fixed facts shared by every line of one image. */
    private record Canvas(int width, int height, int size, int baseline, boolean center, String fill,
            Font font, Integer weight, CursorStyle cursor, String cursorFill, String timing) {
    }

    /** Moments (seconds) at which one line starts, finishes entering, finishes holding and finishes leaving. */
    private record Span(double start, double in, double hold, double out, boolean keep) {
    }

    public String generateTyping(String rawLines, String color, Integer size, Integer width) {
        return generateTyping(rawLines, Options.basic(color, size, width));
    }

    public String generateTyping(String rawLines, Options o) {
        List<String> lines = parseLines(rawLines);
        Animation anim = Animation.parse(o.animation());
        String fill = resolveColor(o.color(), o.theme());
        int fontSize = clamp(o.size() == null ? DEFAULT_SIZE : o.size(), MIN_SIZE, MAX_SIZE);
        int canvasWidth = clamp(o.width() == null ? DEFAULT_WIDTH : o.width(), MIN_WIDTH, MAX_WIDTH);
        Font font = Font.parse(o.font());
        boolean center = parseBool(o.center(), false);
        boolean vCenter = parseBool(o.vCenter(), false);
        boolean repeat = parseBool(o.repeat(), anim != Animation.BLINK);
        double speed = clamp(parseDouble(o.speed(), 1.0), MIN_SPEED, MAX_SPEED);
        double pause = clamp(parseDouble(o.pause(), 1.0), MIN_PAUSE, MAX_PAUSE);
        CursorStyle cursor = CursorStyle.parse(o.cursor(),
                anim == Animation.BLINK ? CursorStyle.BAR : CursorStyle.NONE);
        String cursorFill = parseColor(o.cursorColor());
        if (cursorFill == null) {
            cursorFill = fill;
        }
        int height = fontSize * 2;
        Integer requestedHeight = parseInt(o.height());
        if (requestedHeight != null) {
            height = Math.max(clamp(requestedHeight, MIN_HEIGHT, MAX_HEIGHT), (int) Math.ceil(fontSize * 1.5));
        }
        int baseline = vCenter ? (int) Math.round(height / 2.0 + fontSize * 0.35) : (int) Math.round(fontSize * 1.3);
        Integer weight = parseWeight(o.weight());

        double fade = FADE_SECONDS / speed;
        double slide = SLIDE_SECONDS / speed;
        double hold = HOLD_SECONDS * pause;
        double gap = anim == Animation.BLINK ? 0 : PAUSE_SECONDS * pause;
        Span[] spans = new Span[lines.size()];
        double total = 0;
        for (int i = 0; i < lines.size(); i++) {
            int n = lines.get(i).codePointCount(0, lines.get(i).length());
            boolean keep = !repeat && i == lines.size() - 1;
            double in = switch (anim) {
                case FADE -> fade;
                case SLIDE -> slide;
                default -> n * TYPE_SECONDS_PER_CHAR / speed;
            };
            double out = switch (anim) {
                case FADE -> fade;
                case SLIDE -> slide;
                case BLINK -> BLINK_CLEAR_SECONDS;
                default -> n * DELETE_SECONDS_PER_CHAR / speed;
            };
            double lineGap = gap;
            if (keep) {
                out = 0;
                lineGap = 0;
            }
            double start = total;
            double inEnd = start + in;
            double holdEnd = inEnd + hold;
            spans[i] = new Span(start, inEnd, holdEnd, holdEnd + out, keep);
            total = start + (in + hold + out + lineGap);
        }

        String timing = repeat ? String.format(Locale.ROOT, "dur=\"%.2fs\" repeatCount=\"indefinite\"", total)
                : String.format(Locale.ROOT, "dur=\"%.2fs\" repeatCount=\"1\" fill=\"freeze\"", total);
        Canvas c = new Canvas(canvasWidth, height, fontSize, baseline, center, fill, font, weight, cursor,
                cursorFill, timing);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                        + "role=\"img\" aria-label=\"%s\">%n",
                canvasWidth, height, canvasWidth, height, escapeXml(String.join(", ", lines))));
        for (int i = 0; i < lines.size(); i++) {
            appendLine(sb, anim, c, i, lines.get(i), spans[i], total);
        }
        sb.append("</svg>");
        return sb.toString();
    }

    private void appendLine(StringBuilder sb, Animation anim, Canvas c, int i, String line, Span s, double total) {
        double fullWidth = Math.min(renderedWidth(line, c.size(), c.font().ratio) + 2, c.width());
        double left = c.center() ? (c.width() - fullWidth) / 2.0 : 0;
        String keyTimes = String.format(Locale.ROOT, "0;%.4f;%.4f;%.4f;%.4f;1",
                s.start() / total, s.in() / total, s.hold() / total, s.out() / total);
        String textAttrs = String.format(Locale.ROOT, "%s y=\"%d\"", c.center()
                ? String.format(Locale.ROOT, "x=\"%.2f\" text-anchor=\"middle\"", c.width() / 2.0) : "x=\"1\"",
                c.baseline());
        String textTail = String.format(Locale.ROOT, "fill=\"#%s\" font-size=\"%d\" font-family=\"%s\"%s "
                + "xml:space=\"preserve\">%s</text>", c.fill(), c.size(), c.font().stack,
                c.weight() == null ? "" : " font-weight=\"" + c.weight() + "\"", escapeXml(line));

        if (anim.clipped()) {
            String shown = num(fullWidth);
            String widthValues = join("0", "0", shown, shown, s.keep() ? shown : "0", s.keep() ? shown : "0");
            sb.append(String.format(Locale.ROOT,
                    "  <clipPath id=\"c%d\"><rect x=\"%s\" y=\"0\" height=\"%d\" width=\"0\">"
                            + "<animate attributeName=\"width\" values=\"%s\" keyTimes=\"%s\" %s/>",
                    i, num(left), c.height(), widthValues, keyTimes, c.timing()));
            if (anim == Animation.ERASE_LEFT) {
                String l = num(left);
                String r = num(left + fullWidth);
                sb.append(String.format(Locale.ROOT,
                        "<animate attributeName=\"x\" values=\"%s\" keyTimes=\"%s\" %s/>",
                        join(l, l, l, l, s.keep() ? l : r, l), keyTimes, c.timing()));
            }
            if (c.font().proportional) {
                appendHoldReveal(sb, c, s, left, fullWidth, keyTimes);
            }
            sb.append(String.format(Locale.ROOT, "</rect></clipPath>%n"));
            sb.append(String.format(Locale.ROOT, "  <text %s clip-path=\"url(#c%d)\" %s%n", textAttrs, i, textTail));
            if (c.cursor() != CursorStyle.NONE) {
                appendFollowingCursor(sb, anim, c, s, left, fullWidth, keyTimes, total);
            }
            return;
        }

        String open;
        if (anim == Animation.FADE) {
            open = String.format(Locale.ROOT, "  <g opacity=\"0\"><animate attributeName=\"opacity\" values=\"%s\" "
                    + "keyTimes=\"%s\" %s/>%n", join("0", "0", "1", "1", s.keep() ? "1" : "0", s.keep() ? "1" : "0"),
                    keyTimes, c.timing());
        } else {
            String d = num(c.height() + c.size());
            String from = "0 " + d;
            String to = "0 -" + d;
            open = String.format(Locale.ROOT, "  <g transform=\"translate(0 %s)\"><animateTransform "
                    + "attributeName=\"transform\" type=\"translate\" values=\"%s\" keyTimes=\"%s\" %s/>%n",
                    d, join(from, from, "0 0", "0 0", s.keep() ? "0 0" : to, s.keep() ? "0 0" : to), keyTimes,
                    c.timing());
        }
        sb.append(open);
        sb.append(String.format(Locale.ROOT, "    <text %s %s%n", textAttrs, textTail));
        if (c.cursor() != CursorStyle.NONE) {
            sb.append("    ").append(cursorRect(c, num(cursorX(c, left + fullWidth)), "")).append(System.lineSeparator());
        }
        sb.append(String.format(Locale.ROOT, "  </g>%n"));
    }

    /**
     * Proportional glyph widths are only estimated, so while a line is held the reveal is widened to the whole
     * canvas. The extra size is added on top of the typing animation and is dropped when the line starts leaving.
     */
    private void appendHoldReveal(StringBuilder sb, Canvas c, Span s, double left, double fullWidth,
            String keyTimes) {
        String none = "0";
        String extraWidth = num(Math.max(0, c.width() - fullWidth));
        String extraX = num(-left);
        String kept = s.keep() ? extraWidth : none;
        String keptX = s.keep() ? extraX : none;
        sb.append(String.format(Locale.ROOT,
                "<animate attributeName=\"width\" additive=\"sum\" calcMode=\"discrete\" values=\"%s\" "
                        + "keyTimes=\"%s\" %s/>",
                join(none, none, extraWidth, kept, kept, kept), keyTimes, c.timing()));
        sb.append(String.format(Locale.ROOT,
                "<animate attributeName=\"x\" additive=\"sum\" calcMode=\"discrete\" values=\"%s\" "
                        + "keyTimes=\"%s\" %s/>",
                join(none, none, extraX, keptX, keptX, keptX), keyTimes, c.timing()));
    }
    private void appendFollowingCursor(StringBuilder sb, Animation anim, Canvas c, Span s, double left, double fullWidth,
            String keyTimes, double total) {
        String from = num(cursorX(c, left));
        String to = num(cursorX(c, left + fullWidth));
        String leave = s.keep() || anim != Animation.TYPE ? to : from;
        String xValues = join(from, from, to, to, leave, s.keep() ? to : from);
        String move = String.format(Locale.ROOT, "<animate attributeName=\"x\" values=\"%s\" keyTimes=\"%s\" %s/>",
                xValues, keyTimes, c.timing());
        List<String> vals = new ArrayList<>();
        List<String> times = new ArrayList<>();
        if (s.start() > 0) {
            vals.add("0");
            times.add("0");
        }
        vals.add("1");
        times.add(String.format(Locale.ROOT, "%.4f", s.start() / total));
        if (!s.keep()) {
            vals.add("0");
            times.add(String.format(Locale.ROOT, "%.4f", s.out() / total));
        }
        String window = vals.size() < 2 ? "" : String.format(Locale.ROOT,
                "<animate attributeName=\"opacity\" values=\"%s\" keyTimes=\"%s\" calcMode=\"discrete\" %s/>",
                String.join(";", vals), String.join(";", times), c.timing());
        sb.append(window.isEmpty() ? "  <g>" : "  <g opacity=\"0\">").append(window).append(cursorRect(c, from, move))
                .append("</g>").append(System.lineSeparator());
    }

    private static double cursorX(Canvas c, double x) {
        return clamp(x, 0, c.width() - cursorWidth(c));
    }

    private static int cursorWidth(Canvas c) {
        return switch (c.cursor()) {
            case BAR -> Math.max(2, (int) Math.round(c.size() * 0.1));
            default -> Math.max(4, (int) Math.round(c.size() * CHAR_RATIO));
        };
    }

    private static String cursorRect(Canvas c, String x, String extra) {
        boolean underscore = c.cursor() == CursorStyle.UNDERSCORE;
        int h = underscore ? Math.max(2, (int) Math.round(c.size() * 0.1)) : (int) Math.round(c.size() * 1.05);
        int y = underscore ? c.baseline() + (int) Math.round(c.size() * 0.1)
                : c.baseline() - (int) Math.round(c.size() * 0.85);
        return String.format(Locale.ROOT, "<rect x=\"%s\" y=\"%d\" width=\"%d\" height=\"%d\" fill=\"#%s\">%s"
                + "<animate attributeName=\"opacity\" values=\"1;0\" keyTimes=\"0;0.5\" calcMode=\"discrete\" "
                + "dur=\"1s\" repeatCount=\"indefinite\"/></rect>", x, y, cursorWidth(c), h, c.cursorFill(), extra);
    }

    private static String num(double v) {
        return v == 0 ? "0" : String.format(Locale.ROOT, "%.2f", v);
    }

    private static String join(String... v) {
        return String.join(";", v);
    }

    private static String resolveColor(String color, String theme) {
        String c = parseColor(color);
        if (c == null) {
            c = parseColor(Themes.colors(theme).get("title_color"));
        }
        return c == null ? DEFAULT_COLOR : c;
    }

    private static String parseColor(String color) {
        if (color != null) {
            var m = HEX.matcher(color.strip());
            if (m.matches()) {
                return m.group(1).toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    private static boolean parseBool(String raw, boolean fallback) {
        if (raw == null) {
            return fallback;
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> fallback;
        };
    }

    private static Integer parseInt(String raw) {
        Double d = parseDouble(raw);
        return d == null ? null : (int) Math.max(Integer.MIN_VALUE / 2, Math.min(Integer.MAX_VALUE / 2, d));
    }

    private static double parseDouble(String raw, double fallback) {
        Double d = parseDouble(raw);
        return d == null ? fallback : d;
    }

    private static Double parseDouble(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            double d = Double.parseDouble(raw.strip());
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseWeight(String raw) {
        Integer w = parseInt(raw);
        return w == null ? null : (int) Math.round(clamp(w, MIN_WEIGHT, MAX_WEIGHT) / 100.0) * 100;
    }

    /** Estimates rendered text width: wide glyphs take 1em, the rest take {@link #CHAR_RATIO} em. */
    static double renderedWidth(String line, int fontSize) {
        return renderedWidth(line, fontSize, CHAR_RATIO);
    }

    static double renderedWidth(String line, int fontSize, double ratio) {
        double em = line.codePoints().mapToDouble(cp -> isWide(cp) ? 1.0 : ratio).sum();
        return em * fontSize;
    }

    private static boolean isWide(int cp) {
        return (cp >= 0x1100 && cp <= 0x115F)
                || (cp >= 0x2E80 && cp <= 0xA4CF)
                || (cp >= 0xAC00 && cp <= 0xD7A3)
                || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFE30 && cp <= 0xFE6F)
                || (cp >= 0xFF00 && cp <= 0xFF60)
                || (cp >= 0xFFE0 && cp <= 0xFFE6)
                || (cp >= 0x1F300 && cp <= 0x1F64F)
                || (cp >= 0x1F900 && cp <= 0x1F9FF)
                || (cp >= 0x20000 && cp <= 0x3FFFD);
    }

    static String normalizeColor(String color) {
        if (color != null) {
            var m = HEX.matcher(color.strip());
            if (m.matches()) {
                return m.group(1).toLowerCase(Locale.ROOT);
            }
        }
        return DEFAULT_COLOR;
    }

    static String escapeXml(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&apos;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** Drops characters that are not allowed in XML 1.0 documents. */
    private static String sanitize(String s) {
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            boolean ok = cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD && cp != 0xFFFE)
                    || (cp >= 0x10000 && cp <= 0x10FFFF);
            if (ok) {
                out.appendCodePoint(cp);
            }
        });
        return out.toString();
    }

    private static String truncate(String s, int maxCodePoints) {
        if (s.codePointCount(0, s.length()) <= maxCodePoints) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, maxCodePoints));
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
