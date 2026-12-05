package com.n33miaz.stats.service;

/**
 * Text width estimation for badge labels, based on per-character advance widths
 * (1000 units per em) of a bold sans-serif face scaled to the badge font size.
 * The table is static so the result does not depend on fonts installed on the host.
 */
final class BadgeTextMetrics {

    static final double FONT_SIZE = 14.0;

    /** Semibold UI faces are slightly narrower than the bold reference table. */
    static final double SEMIBOLD_FACTOR = 0.94;

    private static final int DEFAULT_ADVANCE = 556;

    /** Advances for ASCII 32..126. */
    private static final int[] ASCII = {
            278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
            975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
            667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
            333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
            611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584
    };

    private BadgeTextMetrics() {
    }

    static boolean isInvisible(char c) {
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT;
    }

    static int textWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int units = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isInvisible(c)) {
                continue;
            }
            units += (c >= 32 && c <= 126) ? ASCII[c - 32] : DEFAULT_ADVANCE;
        }
        return (int) Math.ceil(units * FONT_SIZE / 1000.0 * SEMIBOLD_FACTOR);
    }
}
