package com.n33miaz.stats.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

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

    private static final double CHAR_RATIO = 0.6;
    private static final double TYPE_SECONDS_PER_CHAR = 0.08;
    private static final double DELETE_SECONDS_PER_CHAR = 0.04;
    private static final double HOLD_SECONDS = 1.5;
    private static final double PAUSE_SECONDS = 0.4;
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

    public String generateTyping(String rawLines, String color, Integer size, Integer width) {
        List<String> lines = parseLines(rawLines);
        String fill = normalizeColor(color);
        int fontSize = clamp(size == null ? DEFAULT_SIZE : size, MIN_SIZE, MAX_SIZE);
        int canvasWidth = clamp(width == null ? DEFAULT_WIDTH : width, MIN_WIDTH, MAX_WIDTH);
        int height = fontSize * 2;
        int baseline = (int) Math.round(fontSize * 1.3);

        double[] durations = new double[lines.size()];
        double total = 0;
        for (int i = 0; i < lines.size(); i++) {
            int n = lines.get(i).codePointCount(0, lines.get(i).length());
            durations[i] = n * TYPE_SECONDS_PER_CHAR + HOLD_SECONDS + n * DELETE_SECONDS_PER_CHAR + PAUSE_SECONDS;
            total += durations[i];
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" viewBox=\"0 0 %d %d\" "
                        + "role=\"img\" aria-label=\"%s\">%n",
                canvasWidth, height, canvasWidth, height, escapeXml(String.join(", ", lines))));

        double start = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int n = line.codePointCount(0, line.length());
            double fullWidth = Math.min(renderedWidth(line, fontSize) + 2, canvasWidth);
            double typeEnd = start + n * TYPE_SECONDS_PER_CHAR;
            double holdEnd = typeEnd + HOLD_SECONDS;
            double deleteEnd = holdEnd + n * DELETE_SECONDS_PER_CHAR;

            String keyTimes = String.format(Locale.ROOT, "0;%.4f;%.4f;%.4f;%.4f;1",
                    start / total, typeEnd / total, holdEnd / total, deleteEnd / total);
            String values = String.format(Locale.ROOT, "0;0;%.2f;%.2f;0;0", fullWidth, fullWidth);

            sb.append(String.format(Locale.ROOT,
                    "  <clipPath id=\"c%d\"><rect x=\"0\" y=\"0\" height=\"%d\" width=\"0\">"
                            + "<animate attributeName=\"width\" values=\"%s\" keyTimes=\"%s\" "
                            + "dur=\"%.2fs\" repeatCount=\"indefinite\"/></rect></clipPath>%n",
                    i, height, values, keyTimes, total));
            sb.append(String.format(Locale.ROOT,
                    "  <text x=\"1\" y=\"%d\" clip-path=\"url(#c%d)\" fill=\"#%s\" font-size=\"%d\" "
                            + "font-family=\"'Courier New', Courier, monospace\" "
                            + "xml:space=\"preserve\">%s</text>%n",
                    baseline, i, fill, fontSize, escapeXml(line)));
            start += durations[i];
        }
        sb.append("</svg>");
        return sb.toString();
    }

    /** Estimates rendered text width: wide glyphs take 1em, the rest take {@link #CHAR_RATIO} em. */
    static double renderedWidth(String line, int fontSize) {
        double em = line.codePoints().mapToDouble(cp -> isWide(cp) ? 1.0 : CHAR_RATIO).sum();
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
}
