package com.n33miaz.stats.service;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure text helpers shared by the SVG card renderers: escaping, truncation,
 * wrapping, width estimation and number/duration/date formatting.
 */
final class SvgText {

    private SvgText() {
    }

    /** Escapes markup and drops characters that would make the document invalid. */
    static String escapeHtml(String s) {
        if (s == null)
            return "";
        return stripInvalidXml(s).replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    /** Drops characters that are not allowed in XML 1.0 documents, lone surrogates included. */
    static String stripInvalidXml(String s) {
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            boolean ok = cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || cp >= 0x10000;
            if (ok) {
                out.appendCodePoint(cp);
            }
        });
        return out.toString();
    }

    static String truncate(String text, int max) {
        if (text == null)
            return "";
        return text.length() > max ? prefix(text, max) + "..." : text;
    }

    /** First {@code end} chars, or one less when the cut would split a surrogate pair. */
    private static String prefix(String text, int end) {
        boolean splitsPair = end > 0 && end < text.length()
                && Character.isSurrogatePair(text.charAt(end - 1), text.charAt(end));
        return text.substring(0, splitsPair ? end - 1 : end);
    }

    static String kFormatter(int num) {
        if (num > 999) {
            return String.format("%.1fk", num / 1000.0);
        }
        return String.valueOf(num);
    }

    static List<String> wrapText(String text, int lineLimit, int maxLines) {
        List<String> lines = new ArrayList<>();
        String[] words = text.split(" ");
        StringBuilder currentLine = new StringBuilder();
        for (String word : words) {
            if (currentLine.length() + word.length() + 1 > lineLimit) {
                lines.add(currentLine.toString());
                currentLine = new StringBuilder();
                if (lines.size() >= maxLines) {
                    String lastLine = lines.get(lines.size() - 1);
                    if (lastLine.length() > 3)
                        lines.set(lines.size() - 1, prefix(lastLine, lastLine.length() - 3) + "...");
                    return lines;
                }
            }
            if (!currentLine.isEmpty())
                currentLine.append(" ");
            currentLine.append(word);
        }
        if (!currentLine.isEmpty())
            lines.add(currentLine.toString());
        return lines;
    }

    static int estimateTextWidth(String text) {
        if (text == null)
            return 0;
        int width = 0;
        for (char c : text.toCharArray()) {
            if (Character.isUpperCase(c)) {
                width += 9;
            } else if (c == 'i' || c == 'l' || c == 't' || c == ' ' || c == '.' || c == '-') {
                width += 4;
            } else {
                width += 7;
            }
        }
        return width;
    }

    static String capitalizeTitle(String text) {
        if (text == null || text.isEmpty())
            return "";
        int first = text.offsetByCodePoints(0, 1);
        return text.substring(0, first).toUpperCase() + text.substring(first);
    }

    static String formatDurationShort(long totalSeconds) {
        if (totalSeconds == 0)
            return "0m";
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0)
            return minutes == 0 ? hours + "h" : hours + "h " + minutes + "m";
        return minutes + "m";
    }

    static String formatDurationFull(long totalSeconds) {
        if (totalSeconds == 0)
            return "0m";
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0) {
            return String.format("%dh %02dm", hours, minutes);
        }
        return minutes + "m";
    }

    static String formatDateDDMM(String isoDate) {
        try {
            java.time.LocalDate date = java.time.LocalDate.parse(isoDate);
            return String.format("%02d/%02d", date.getDayOfMonth(), date.getMonthValue());
        } catch (Exception e) {
            return isoDate;
        }
    }
}
