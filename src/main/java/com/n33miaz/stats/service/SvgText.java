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

    static String escapeHtml(String s) {
        if (s == null)
            return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    static String truncate(String text, int max) {
        if (text == null)
            return "";
        return text.length() > max ? text.substring(0, max) + "..." : text;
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
                        lines.set(lines.size() - 1, lastLine.substring(0, lastLine.length() - 3) + "...");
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
        return text.substring(0, 1).toUpperCase() + text.substring(1);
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
