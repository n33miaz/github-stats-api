package com.n33miaz.stats.style;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finishing pass over a rendered card: corner radius, background texture, crisper icons and the
 * font of the green time badges. {@link Variant#CLASSIC} returns the card untouched.
 */
public final class CardStyle {

    /** Look of the card surface. */
    public enum Variant {
        CLASSIC(10, 6, null),
        SOFT(14, 8, BadgeFont.SANS),
        GLASS(16, 10, BadgeFont.ROUNDED),
        CRISP(8, 5, BadgeFont.MONO);

        final int cardRadius;
        final int badgeRadius;
        final BadgeFont defaultFont;

        Variant(int cardRadius, int badgeRadius, BadgeFont defaultFont) {
            this.cardRadius = cardRadius;
            this.badgeRadius = badgeRadius;
            this.defaultFont = defaultFont;
        }

        public static Variant parse(String value, Variant fallback) {
            if (value == null || value.isBlank()) return fallback;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }
    }

    /** Font of the green total and daily time badges. */
    public enum BadgeFont {
        SANS("600 11.5px 'Segoe UI Variable Text', 'Segoe UI', system-ui, -apple-system, BlinkMacSystemFont, 'Helvetica Neue', Arial, sans-serif", "0.2px"),
        ROUNDED("700 11px ui-rounded, 'SF Pro Rounded', 'Nunito', 'Varela Round', 'Segoe UI', system-ui, sans-serif", "0.3px"),
        MONO("600 11px ui-monospace, 'Cascadia Mono', 'SF Mono', Menlo, Consolas, 'Liberation Mono', monospace", "0px");

        final String font;
        final String letterSpacing;

        BadgeFont(String font, String letterSpacing) {
            this.font = font;
            this.letterSpacing = letterSpacing;
        }

        public static BadgeFont parse(String value, BadgeFont fallback) {
            if (value == null || value.isBlank()) return fallback;
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }
    }

    private static final Pattern ROOT = Pattern.compile("<svg\\b[^>]*>");
    /** Surface of a card, or of the contribution grid, which writes the same rect in another order. */
    private static final Pattern CARD_BG = Pattern.compile(
            "<rect x=\"0\\.5\" y=\"0\\.5\" rx=\"10\" height=\"(?<height>\\d+)\" width=\"(?<width>\\d+)\""
                    + "|<rect x=\"\\.5\" y=\"\\.5\" width=\"(?<gridWidth>\\d+)\" height=\"(?<gridHeight>\\d+)\" rx=\"6\"");
    private static final Pattern BADGE_RECT = Pattern.compile("(<rect [^>]*?)rx=\"6\"([^>]*stroke-width=\"1\")");
    private static final Pattern TIME_TEXT = Pattern.compile(
            "<text ([^>]*?)font-size=\"1[01]\" font-weight=\"(?:600|bold)\" fill=\"(#[0-9a-fA-F]{3,8})\">");
    private static final Pattern THUMB_CLIP = Pattern.compile("(<clipPath id=\"clip-(?:main|square)\"><rect [^>]*?)rx=\"[46]\"");

    private CardStyle() {
    }

    public static String apply(String svg, Variant variant, BadgeFont font) {
        if (svg == null || variant == null || variant == Variant.CLASSIC && font == null) return svg;
        Matcher root = ROOT.matcher(svg);
        if (!root.find()) return svg;
        BadgeFont badgeFont = font != null ? font : variant.defaultFont;
        boolean card = CARD_BG.matcher(svg).find();
        boolean timeBadge = badgeFont != null && TIME_TEXT.matcher(svg).find();
        boolean badgeRow = variant != Variant.CLASSIC && BADGE_RECT.matcher(svg).find();
        if (!card && !timeBadge && !badgeRow) return svg;
        String out = svg;
        if (variant != Variant.CLASSIC) {
            out = surface(out, variant);
            out = BADGE_RECT.matcher(out).replaceAll("$1rx=\"" + variant.badgeRadius + "\"$2");
            out = THUMB_CLIP.matcher(out).replaceAll("$1rx=\"" + Math.max(4, variant.badgeRadius) + "\"");
        }
        if (badgeFont != null) {
            out = TIME_TEXT.matcher(out).replaceAll("<text $1class=\"cs-time\" fill=\"$2\">");
        }
        String css = css(variant, badgeFont);
        Matcher head = ROOT.matcher(out);
        head.find();
        String rootTag = head.group();
        String styledRoot = variant == Variant.CLASSIC || rootTag.contains("text-rendering=") ? rootTag
                : rootTag.substring(0, rootTag.length() - (rootTag.endsWith("/>") ? 2 : 1)).stripTrailing()
                        + " text-rendering=\"geometricPrecision\"" + (rootTag.endsWith("/>") ? "/>" : ">");
        return out.substring(0, head.start()) + styledRoot + "<style>" + css + "</style>" + out.substring(head.end());
    }

    private static String surface(String svg, Variant variant) {
        Matcher bg = CARD_BG.matcher(svg);
        StringBuilder out = new StringBuilder(svg.length() + 512);
        int from = 0;
        boolean first = true;
        while (bg.find(from)) {
            int close = svg.indexOf('>', bg.end());
            if (close < 0) break;
            boolean grid = bg.group("height") == null;
            int height = Integer.parseInt(bg.group(grid ? "gridHeight" : "height"));
            int width = Integer.parseInt(bg.group(grid ? "gridWidth" : "width"));
            String rect = svg.substring(bg.start(), close + 1)
                    .replaceFirst("rx=\"(?:10|6)\"", "rx=\"" + variant.cardRadius + "\"");
            String overlay = String.format(Locale.US,
                    "<rect x=\"1\" y=\"1\" rx=\"%s\" height=\"%d\" width=\"%d\" fill=\"url(#cs-tex)\" class=\"cs-tex\"/>"
                            + "<path d=\"M%d 1.5 H%d\" stroke=\"#ffffff\" stroke-opacity=\"%s\" stroke-linecap=\"round\" class=\"cs-hl\"/>",
                    variant.cardRadius - 0.5, height - 1, width - 1, variant.cardRadius + 2, width - variant.cardRadius - 2,
                    variant == Variant.CRISP ? "0" : "0.06");
            out.append(svg, from, bg.start()).append(first ? defs(variant) : "").append(rect).append(overlay);
            first = false;
            from = close + 1;
        }
        return out.append(svg, from, svg.length()).toString();
    }

    private static String defs(Variant variant) {
        return switch (variant) {
            case SOFT -> "<defs><linearGradient id=\"cs-tex\" x1=\"0\" y1=\"0\" x2=\"0\" y2=\"1\">"
                    + "<stop offset=\"0\" stop-color=\"#ffffff\" stop-opacity=\"0.035\"/>"
                    + "<stop offset=\"0.55\" stop-color=\"#ffffff\" stop-opacity=\"0\"/>"
                    + "<stop offset=\"1\" stop-color=\"#000000\" stop-opacity=\"0.08\"/></linearGradient></defs>";
            case GLASS -> "<defs><radialGradient id=\"cs-tex\" cx=\"0.12\" cy=\"0\" r=\"1.1\">"
                    + "<stop offset=\"0\" stop-color=\"#ffffff\" stop-opacity=\"0.07\"/>"
                    + "<stop offset=\"0.45\" stop-color=\"#ffffff\" stop-opacity=\"0.015\"/>"
                    + "<stop offset=\"1\" stop-color=\"#000000\" stop-opacity=\"0.12\"/></radialGradient></defs>";
            case CRISP -> "<defs><pattern id=\"cs-tex\" width=\"4\" height=\"4\" patternUnits=\"userSpaceOnUse\">"
                    + "<circle cx=\"1\" cy=\"1\" r=\"0.45\" fill=\"#ffffff\" fill-opacity=\"0.035\"/></pattern></defs>";
            case CLASSIC -> "";
        };
    }

    private static String css(Variant variant, BadgeFont font) {
        StringBuilder css = new StringBuilder();
        if (variant != Variant.CLASSIC) {
            css.append(".cs-tex,.cs-hl{pointer-events:none}")
                    .append(".icon,.icon path{shape-rendering:geometricPrecision}")
                    .append("image{image-rendering:optimizeQuality}");
        }
        if (font != null) {
            css.append(".cs-time{font:").append(font.font).append(";letter-spacing:").append(font.letterSpacing)
                    .append(";font-variant-numeric:tabular-nums}");
        }
        return css.toString();
    }
}
