package com.n33miaz.stats.service;

import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class SvgService {

    /** Default distance, in pixels, between two rows of the stats card. */
    public static final int DEFAULT_STATS_ROW_SPACING = 28;
    /** Default rank ring radius as a fraction of the rows block height. */
    public static final double DEFAULT_STATS_RING_RATIO = 0.3;
    /** Default height of the stats and streak cards, which always share it. */
    public static final int DEFAULT_STATS_CARD_HEIGHT = 210;
    // Lowest height that keeps the bottom badge clear of the streak card's date line.
    static final int MIN_STATS_CARD_HEIGHT = 205;
    /**
     * Default height of the stats and streak cards when neither shows the coding time badge:
     * the streak content spans 23..166, so 23 px stay below it as above it.
     */
    public static final int DEFAULT_STATS_CARD_COMPACT_HEIGHT = 189;
    // Lowest compact height that still clears the streak card's date line and the last stats row.
    static final int MIN_STATS_CARD_COMPACT_HEIGHT = 170;

    private static final int STATS_FIRST_ROW_Y = 40;
    private static final int STATS_ROW_COUNT = 5;
    // Extent of a row around its y: the 16px icon starts 10px above it.
    private static final int STATS_ROW_TOP = -10;
    private static final int STATS_ROW_BOTTOM = 6;
    private static final int STATS_BADGE_BOTTOM_OFFSET = 35;
    private static final int STATS_RANK_COLUMN_WIDTH = 100;
    private static final int STATS_RING_STROKE = 6;

    @Value("${cards.stats.row-spacing:" + DEFAULT_STATS_ROW_SPACING + "}")
    private int statsRowSpacing = DEFAULT_STATS_ROW_SPACING;

    @Value("${cards.stats.ring-ratio:" + DEFAULT_STATS_RING_RATIO + "}")
    private double statsRingRatio = DEFAULT_STATS_RING_RATIO;

    @Value("${cards.stats.height:" + DEFAULT_STATS_CARD_HEIGHT + "}")
    private int statsCardHeight = DEFAULT_STATS_CARD_HEIGHT;

    @Value("${cards.stats.compact-height:" + DEFAULT_STATS_CARD_COMPACT_HEIGHT + "}")
    private int statsCardCompactHeight = DEFAULT_STATS_CARD_COMPACT_HEIGHT;

    private final Clock clock;

    public SvgService(Clock clock) {
        this.clock = clock;
    }

    // --- TESTE ---
    public String generateTestSvg(String text) {
        return """
                <svg width="400" height="100" xmlns="http://www.w3.org/2000/svg">
                    <rect width="100%%" height="100%%" fill="#0D1117" rx="10" ry="10"/>
                    <text x="50%%" y="50%%" dominant-baseline="middle" text-anchor="middle"
                          fill="#762075" font-family="Segoe UI, Helvetica, Arial, sans-serif" font-weight="bold" font-size="24">
                        %s
                    </text>
                </svg>
                """
                .formatted(escapeHtml(text));
    }

    // --- LOADING CARD ---
    public String generateLoadingCard(String message, int width, int height, Map<String, String> colors,
            boolean hideBorder) {
        String textColor = colors.getOrDefault("text_color", "434d58");
        String bgColor = colors.getOrDefault("bg_color", "fffefe");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");
        String titleColor = colors.getOrDefault("title_color", "2f80ed");

        return """
                <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <style>
                        .text { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                        .pulse { animation: pulse 1.5s infinite ease-in-out; }
                        @keyframes pulse { 0%% { opacity: 0.5; } 50%% { opacity: 1; } 100%% { opacity: 0.5; } }
                    </style>
                    <rect x="0.5" y="0.5" rx="10" height="99%%" width="%d" fill="#%s" stroke="#%s" stroke-opacity="%s" />
                    <g class="pulse">
                        <text x="50%%" y="50%%" text-anchor="middle" dominant-baseline="middle" class="text">
                            ⌛ %s
                        </text>
                        <text x="50%%" y="65%%" text-anchor="middle" font-size="10" fill="#%s" opacity="0.7">
                            Processing... Refresh later.
                        </text>
                    </g>
                </svg>
                """
                .formatted(
                        width, height, width, height,
                        titleColor,
                        width - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                        escapeHtml(message), textColor);
    }

    /**
     * Draws a rounded frame of the given colour over the whole image, for elements that have no
     * background card of their own (the banner).
     */
    public String withFrame(String svg, String color, int radius) {
        java.util.regex.Matcher root = java.util.regex.Pattern
                .compile("<svg[^>]*?\\bwidth=\"(\\d+)\"[^>]*?\\bheight=\"(\\d+)\"").matcher(svg);
        int end = svg.lastIndexOf("</svg>");
        if (!root.find() || end < 0) return svg;
        String frame = String.format(java.util.Locale.US,
                "<rect x=\"0.5\" y=\"0.5\" width=\"%d\" height=\"%d\" rx=\"%d\" fill=\"none\" stroke=\"#%s\" stroke-width=\"1\" class=\"frame\"/>",
                Integer.parseInt(root.group(1)) - 1, Integer.parseInt(root.group(2)) - 1, radius, escapeHtml(color));
        return svg.substring(0, end) + frame + svg.substring(end);
    }

    // --- ESTILOS COMUNS ---
    private String getCommonStyles(Map<String, String> colors) {
        String textColor = colors.getOrDefault("text_color", "c9d1d9");
        String titleColor = colors.getOrDefault("title_color", "762075");

        return """
                    .header { font: 700 18px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                    .stat-label { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                    .stat-value { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                    .desc { font: 400 13px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                    .icon { fill: #%s; }

                    /* Animação Padrão de Entrada */
                    .fade-in { opacity: 0; animation: fadeInUp 0.8s cubic-bezier(0.2, 0.8, 0.2, 1) forwards; }

                    /* Delays padronizados */
                    .d-1 { animation-delay: 0.1s; }
                    .d-2 { animation-delay: 0.25s; }
                    .d-3 { animation-delay: 0.4s; }
                    .d-4 { animation-delay: 0.55s; }
                    .d-5 { animation-delay: 0.7s; }

                    @keyframes fadeInUp {
                        from { opacity: 0; transform: translateY(20px); }
                        to { opacity: 1; transform: translateY(0); }
                    }
                """.formatted(titleColor, colors.getOrDefault("label_color", textColor),
                        colors.getOrDefault("value_color", textColor), colors.getOrDefault("desc_color", textColor),
                        colors.getOrDefault("icon_color", "586069"));
    }

    // --- JUNTAR CARDS ---
    public record SvgMergeItem(String svgContent, String linkUrl) {
    }

    public String mergeSvgsHorizontal(List<SvgMergeItem> items, int gap) {
        if (items == null || items.isEmpty())
            return "";

        StringBuilder content = new StringBuilder();
        int currentX = 0;
        int maxHeight = 0;

        java.util.regex.Pattern widthPat = java.util.regex.Pattern.compile("width=\"(\\d+)\"");
        java.util.regex.Pattern heightPat = java.util.regex.Pattern.compile("height=\"(\\d+)\"");
        java.util.regex.Pattern viewBoxPat = java.util.regex.Pattern.compile("viewBox=\"([^\"]*)\"");

        for (SvgMergeItem item : items) {
            String svg = item.svgContent();
            if (svg == null || svg.isBlank())
                continue;

            java.util.regex.Matcher wM = widthPat.matcher(svg);
            java.util.regex.Matcher hM = heightPat.matcher(svg);

            int w = 0;
            int h = 0;
            if (wM.find())
                w = Integer.parseInt(wM.group(1));
            if (hM.find())
                h = Integer.parseInt(hM.group(1));

            int headerEndIndex = svg.indexOf(">");
            int footerStartIndex = svg.lastIndexOf("</svg>");

            if (headerEndIndex > 0 && footerStartIndex > headerEndIndex) {
                String innerContent = svg.substring(headerEndIndex + 1, footerStartIndex);

                // A nested <svg> keeps percentage coordinates relative to the card, not the row.
                java.util.regex.Matcher vM = viewBoxPat.matcher(svg.substring(0, headerEndIndex));
                String viewBox = vM.find() ? vM.group(1) : "0 0 " + w + " " + h;
                String card = String.format(java.util.Locale.US,
                        "<svg x=\"%d\" y=\"0\" width=\"%d\" height=\"%d\" viewBox=\"%s\">%s</svg>",
                        currentX, w, h, viewBox, innerContent);

                if (item.linkUrl() != null && !item.linkUrl().isEmpty()) {
                    content.append(String.format("<a href=\"%s\" target=\"_blank\">%s</a>",
                            escapeHtml(item.linkUrl()), card));
                } else {
                    content.append(card);
                }

                currentX += w + gap;
                maxHeight = Math.max(maxHeight, h);
            }
        }

        int totalWidth = currentX > 0 ? currentX - gap : 0;

        return String.format(java.util.Locale.US, """
                <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                    %s
                </svg>
                """, totalWidth, maxHeight, totalWidth, maxHeight, content.toString());
    }

    /**
     * Places the items in one row and scales the row down so that it is at most
     * {@code maxWidth} wide. A row that already fits keeps its size.
     */
    public String mergeSvgsRowScaled(List<SvgMergeItem> items, int gap, int maxWidth) {
        String merged = mergeSvgsHorizontal(items, gap);
        java.util.regex.Matcher size = java.util.regex.Pattern
                .compile("^\\s*<svg width=\"(\\d+)\" height=\"(\\d+)\"").matcher(merged);
        if (!size.find()) {
            return merged;
        }
        int width = Integer.parseInt(size.group(1));
        int height = Integer.parseInt(size.group(2));
        if (width <= 0 || width <= maxWidth) {
            return merged;
        }
        double scale = (double) maxWidth / width;
        int scaledHeight = (int) Math.ceil(height * scale);
        int bodyStart = merged.indexOf('>') + 1;
        int bodyEnd = merged.lastIndexOf("</svg>");
        return String.format(java.util.Locale.US, """
                <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">%s</svg>
                """, maxWidth, scaledHeight, width, height, merged.substring(bodyStart, bodyEnd));
    }

    public record BadgeItem(String label, String iconBase64) {
    }

    private static final java.util.regex.Pattern ROOT_SIZE = java.util.regex.Pattern
            .compile("<svg[^>]*?width=\"(\\d+)\"[^>]*?height=\"(\\d+)\"");

    /** Adds a small, low-contrast note in the bottom-right corner; no-op without note or size. */
    public String withFootnote(String svg, String note, Map<String, String> colors) {
        if (svg == null || note == null || note.isBlank()) return svg;
        java.util.regex.Matcher m = ROOT_SIZE.matcher(svg);
        int end = svg.lastIndexOf("</svg>");
        if (!m.find() || end < 0) return svg;
        int width = Integer.parseInt(m.group(1));
        int height = Integer.parseInt(m.group(2));
        String color = colors != null ? colors.getOrDefault("text_color", "8b949e") : "8b949e";
        String text = String.format(java.util.Locale.US,
                "<text class=\"data-age\" x=\"%d\" y=\"%d\" text-anchor=\"end\" font-family=\"'Segoe UI', Ubuntu, Sans-Serif\" font-size=\"9\" fill=\"#%s\" fill-opacity=\"0.55\">%s</text>",
                width - 10, height - 6, color, escapeHtml(note));
        return svg.substring(0, end) + text + svg.substring(end);
    }

    public String generateBadgesGrid(List<BadgeItem> badges, int maxWidth, int gap, Map<String, String> colors,
            boolean hideBorder) {
        String bgColor = colors.getOrDefault("bg_color", "0d1117");
        String borderColor = colors.getOrDefault("border_color", "30363d");
        String textColor = colors.getOrDefault("text_color", "c9d1d9");

        List<List<BadgeItem>> rows = new ArrayList<>();
        List<BadgeItem> currentRow = new ArrayList<>();
        int currentRowWidth = 0;

        for (BadgeItem badge : badges) {
            int badgeWidth = calculateBadgeWidth(badge);

            if (currentRowWidth + badgeWidth > maxWidth && !currentRow.isEmpty()) {
                rows.add(new ArrayList<>(currentRow));
                currentRow.clear();
                currentRowWidth = 0;
            }

            currentRow.add(badge);
            currentRowWidth += badgeWidth + gap;
        }
        if (!currentRow.isEmpty()) {
            rows.add(currentRow);
        }

        StringBuilder content = new StringBuilder();
        int currentY = 1;
        int rowHeight = 35;
        int delay = 0;

        for (List<BadgeItem> row : rows) {
            int rowContentWidth = 0;
            for (BadgeItem b : row) {
                rowContentWidth += calculateBadgeWidth(b);
            }
            rowContentWidth += (row.size() - 1) * gap;

            int startX = (maxWidth - rowContentWidth) / 2;
            int currentX = startX;

            for (BadgeItem badge : row) {
                int w = calculateBadgeWidth(badge);
                content.append(generateSingleBadgeGroup(currentX, currentY, w, 35, badge, bgColor,
                        hideBorder ? null : borderColor,
                        textColor, delay));
                currentX += w + gap;
                delay += 100;
            }
            currentY += rowHeight;
        }

        int totalHeight = currentY + 5;

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                .badge-text { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                                .fade-in { opacity: 0; animation: fadeIn 0.5s ease-out forwards; }
                                @keyframes fadeIn { from { opacity: 0; transform: translateY(5px); } to { opacity: 1; transform: translateY(0); } }
                            </style>
                            %s
                        </svg>
                        """,
                maxWidth, totalHeight, maxWidth, totalHeight,
                textColor,
                content.toString());
    }

    private int calculateBadgeWidth(BadgeItem badge) {
        boolean hasIcon = badge.iconBase64 != null && !badge.iconBase64.isEmpty();
        int textWidth = estimateTextWidthBold(badge.label);
        int padding = 24;
        int iconSpace = hasIcon ? 28 : 0;
        return padding + iconSpace + textWidth;
    }

    private String generateSingleBadgeGroup(int x, int y, int w, int h, BadgeItem item, String bg, String border,
            String text, int delay) {
        String iconContent = "";
        int textX = x + 12;

        if (item.iconBase64 != null && !item.iconBase64.isEmpty()) {
            iconContent = String.format("<image x=\"%d\" y=\"%d\" width=\"20\" height=\"20\" href=\"%s\" />",
                    x + 12, y + 7, item.iconBase64);
            textX += 28;
        }

        int textY = y + (h / 2) + 1;

        return String.format(java.util.Locale.US,
                """
                        <g class="fade-in" style="animation-delay: %dms">
                            <rect x="%d" y="%d" width="%d" height="%d" rx="6" fill="#%s" stroke="#%s" stroke-width="1" stroke-opacity="%s" />
                            %s
                            <text x="%d" y="%d" dominant-baseline="middle" class="badge-text">%s</text>
                        </g>
                        """,
                delay,
                x, y, w, h, bg, border == null ? bg : border, border == null ? "0" : "0.6",
                iconContent,
                textX, textY, escapeHtml(item.label));
    }

    public String generateStandaloneBadge(String label, String iconBase64, Map<String, String> colors, String linkUrl) {
        return generateStandaloneBadge(label, iconBase64, colors, linkUrl, false);
    }

    public String generateStandaloneBadge(String label, String iconBase64, Map<String, String> colors, String linkUrl,
            boolean hideBorder) {
        String bgColor = colors.getOrDefault("bg_color", "0d1117");
        String borderColor = colors.getOrDefault("border_color", "30363d");
        String textColor = colors.getOrDefault("text_color", "c9d1d9");

        int height = 35;
        int textWidth = estimateTextWidthBold(label);
        int paddingLeft = 12;
        int paddingRight = 12;
        boolean hasIcon = iconBase64 != null && !iconBase64.isEmpty();
        int iconSpace = hasIcon ? (20 + 8) : 0;

        int width = paddingLeft + iconSpace + textWidth + paddingRight;

        int iconX = paddingLeft;
        int iconY = 7;
        int textX = hasIcon ? (paddingLeft + 28) : paddingLeft;
        int textY = (height / 2) + 1;

        String iconContent = "";
        if (hasIcon) {
            iconContent = String.format("<image x=\"%d\" y=\"%d\" width=\"20\" height=\"20\" href=\"%s\" />",
                    iconX, iconY, iconBase64);
        }

        String content = String.format(java.util.Locale.US,
                """
                            <rect x="0.5" y="0.5" width="%d" height="%d" rx="6" fill="#%s" stroke="#%s" stroke-width="1" stroke-opacity="%s" />
                            %s
                            <text x="%d" y="%d" dominant-baseline="middle" class="badge-text">%s</text>
                        """,
                width - 1, height - 1, bgColor, borderColor, hideBorder ? "0" : "0.6",
                iconContent,
                textX, textY, escapeHtml(label));

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                .badge-text { font: 600 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                            </style>
                            %s
                        </svg>
                        """,
                width, height, width, height,
                textColor,
                wrapWithLink(content, linkUrl));
    }

    private int estimateTextWidthBold(String text) {
        return BadgeTextMetrics.textWidth(text);
    }

    private static final int REPO_MAX_DESC_LINES = 2;

    // --- CARD DE REPOSITÓRIO (PIN) ---
    public String generateRepoCard(
            GithubResponse.Repository repo,
            Map<String, String> colors,
            boolean hideBorder,
            boolean showDescription,
            String customTitle,
            Integer customTitleSize,
            int minWidth,
            int maxWidth) {

        // Cores
        String bgColor = colors.getOrDefault("bg_color", "fffefe");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");
        String langColor = colors.containsKey("lang_color") ? "#" + colors.get("lang_color")
                : repo.primaryLanguage() != null ? repo.primaryLanguage().color() : "#ccc";

        // Dados
        String langName = repo.primaryLanguage() != null ? repo.primaryLanguage().name() : "N/A";
        String stars = kFormatter(repo.stargazerCount());
        String forks = kFormatter(repo.forkCount());
        int commitCount = (repo.object() != null && repo.object().history() != null)
                ? repo.object().history().totalCount()
                : 0;
        String commits = kFormatter(commitCount);

        // Título e Tamanho
        String displayTitle = (customTitle != null && !customTitle.isEmpty()) ? customTitle : repo.name();
        int headerFontSize = (customTitleSize != null) ? customTitleSize : (showDescription ? 18 : 22);

        // Cálculo de largura
        int paddingX = 40;
        double charWidth = headerFontSize * 0.6;
        int estimatedTitleWidth = (int) (displayTitle.length() * charWidth) + (paddingX * 2);
        int cardWidth = Math.max(minWidth, estimatedTitleWidth);
        cardWidth = Math.min(cardWidth, maxWidth);
        int centerX = cardWidth / 2;

        // Descrição
        String rawDescription = repo.description();
        boolean shouldRenderDesc = showDescription && rawDescription != null && !rawDescription.isEmpty();
        List<String> descLines = new ArrayList<>();
        if (shouldRenderDesc) {
            int charsPerLine = (cardWidth - 50) / 7;
            descLines = wrapText(rawDescription, charsPerLine, REPO_MAX_DESC_LINES);
        }

        // Alturas
        int paddingTop = 40;
        int headerHeight = (int) (headerFontSize * 1.5);
        int descLineHeight = 22;
        int descBlockHeight = shouldRenderDesc ? Math.max(descLines.size() * descLineHeight, 20) : 0;
        int footerHeight = 40;
        int paddingBottom = 15;
        int extraSpacing = shouldRenderDesc ? 10 : 25;
        int totalHeight = paddingTop + headerHeight + descBlockHeight + footerHeight + paddingBottom + extraSpacing;

        int headerY = shouldRenderDesc ? 35 + (headerFontSize / 2) : (totalHeight - footerHeight) / 2 - 5;
        int descStartY = headerY + (headerFontSize / 2) + 15;
        int footerY = totalHeight - 20;

        // Montagem Descrição
        StringBuilder descSvg = new StringBuilder();
        if (shouldRenderDesc) {
            for (int i = 0; i < descLines.size(); i++) {
                descSvg.append(String.format(
                        "<text x=\"%d\" y=\"%d\" text-anchor=\"middle\" class=\"desc\">%s</text>",
                        centerX, descStartY + (i * descLineHeight), escapeHtml(descLines.get(i))));
            }
        }

        // CSS Comum
        String commonCss = getCommonStyles(colors);
        // CSS Específico
        String specificCss = String.format(".header { font-size: %dpx; }", headerFontSize);

        return """
                <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <style>
                        %s
                        %s
                    </style>

                    <rect x="0.5" y="0.5" rx="10" height="%s" width="%s" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                    <!-- HEADER -->
                    <g class="fade-in d-1">
                        <text x="%d" y="%d" text-anchor="middle" class="header">%s</text>
                    </g>

                    <!-- DESCRIÇÃO -->
                    <g class="fade-in d-2">
                        %s
                    </g>

                    <!-- FOOTER -->
                    <g class="fade-in d-3">
                        <circle cx="30" cy="%d" r="5" fill="%s" />
                        <text x="40" y="%d" class="stat-value">%s</text>

                        <g transform="translate(%d, %d)">
                           <svg class="icon" y="-12" viewBox="0 0 16 16" width="14" height="14">
                                <path fill-rule="evenodd" d="M10.5 7.75a2.5 2.5 0 11-5 0 2.5 2.5 0 015 0zm1.43.75a4.002 4.002 0 01-7.86 0H.75a.75.75 0 110-1.5h3.32a4.001 4.001 0 017.86 0h3.32a.75.75 0 110 1.5h-3.32z"/>
                           </svg>
                           <text x="18" class="stat-value">%s</text>
                        </g>

                        <g transform="translate(%d, %d)">
                            <text x="10" text-anchor="end" class="stat-value">%s</text>
                            <svg class="icon" x="-15" y="-12" viewBox="0 0 16 16" width="14" height="14">
                                <path fill-rule="evenodd" d="M8 .25a.75.75 0 01.673.418l1.882 3.815 4.21.612a.75.75 0 01.416 1.279l-3.046 2.97.719 4.192a.75.75 0 01-1.088.791L8 12.347l-3.766 1.98a.75.75 0 01-1.088-.79l.72-4.194L.818 6.374a.75.75 0 01.416-1.28l4.21-.611L7.327.668A.75.75 0 018 .25z"/>
                            </svg>
                            <g transform="translate(-45, 0)">
                                <text x="12" text-anchor="end" class="stat-value">%s</text>
                                <svg class="icon" x="-14" y="-12" viewBox="0 0 16 16" width="14" height="14">
                                    <path fill-rule="evenodd" d="M5 3.25a.75.75 0 11-1.5 0 .75.75 0 011.5 0zm0 2.122a2.25 2.25 0 10-1.5 0v.878A2.25 2.25 0 005.75 8.5h1.5v2.128a2.251 2.251 0 101.5 0V8.5h1.5a2.25 2.25 0 002.25-2.25v-.878a2.25 2.25 0 10-1.5 0v.878a.75.75 0 01-.75.75h-4.5A.75.75 0 015 6.25v-.878zm3.75 7.378a.75.75 0 11-1.5 0 .75.75 0 011.5 0zm3-8.75a.75.75 0 100-1.5.75.75 0 000 1.5z"/>
                                </svg>
                            </g>
                        </g>
                    </g>
                </svg>
                """
                .formatted(
                        cardWidth, totalHeight, cardWidth, totalHeight,
                        commonCss, specificCss,
                        totalHeight - 1, cardWidth - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                        centerX, headerY, escapeHtml(displayTitle),
                        descSvg.toString(),
                        footerY - 5, escapeHtml(langColor), footerY, escapeHtml(langName),
                        40 + estimateTextWidth(langName) + 10,
                        footerY,
                        commits,
                        cardWidth - 35, footerY, stars, forks);
    }

    // --- PROJECT BANNER ---
    private String bannerIconMarkup(String icon, String title, String logoColor, double x, double y,
            double size, double scale, String bookPaths) {
        String kind = icon == null || icon.isBlank() ? BANNER_ICON_BOOK : icon.trim();
        if (kind.equalsIgnoreCase(BANNER_ICON_BOOK)) {
            return String.format(java.util.Locale.US, "<g transform=\"translate(%.1f, %.1f) scale(%.1f)\">%s</g>",
                    x, y, scale, bookPaths);
        }
        if (kind.equalsIgnoreCase(BANNER_ICON_MONOGRAM)) {
            String initials = monogramInitials(title);
            if (initials.isEmpty()) {
                return "";
            }
            return String.format(java.util.Locale.US, """
                    <g class="banner-monogram">
                                        <rect x="%.1f" y="%.1f" width="%.1f" height="%.1f" rx="24" fill="#%s" fill-opacity="0.15" stroke="#%s" stroke-opacity="0.5" stroke-width="2" />
                                        <text x="%.1f" y="%.1f" text-anchor="middle" dominant-baseline="central" style="font: 700 44px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s;">%s</text>
                                    </g>""",
                    x, y, size, size, logoColor, logoColor,
                    x + size / 2, y + size / 2, logoColor, escapeHtml(initials));
        }
        if (kind.startsWith(SVG_DATA_URI_PREFIX)) {
            return String.format(java.util.Locale.US,
                    "<image x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" href=\"%s\" />",
                    x, y, size, size, escapeHtml(kind));
        }
        return "";
    }

    private static String monogramInitials(String title) {
        if (title == null) {
            return "";
        }
        String[] words = title.trim().split("[^\\p{L}\\p{N}]+");
        StringBuilder out = new StringBuilder();
        for (String w : words) {
            if (!w.isEmpty() && out.codePointCount(0, out.length()) < 2) {
                out.appendCodePoint(w.codePointAt(0));
            }
        }
        if (out.codePointCount(0, out.length()) == 1) {
            String first = java.util.Arrays.stream(words).filter(w -> !w.isEmpty()).findFirst().orElse("");
            if (first.codePointCount(0, first.length()) > 1) {
                out.appendCodePoint(first.codePointAt(first.offsetByCodePoints(0, 1)));
            }
        }
        return out.toString().toUpperCase(java.util.Locale.ROOT);
    }

    public static final String BANNER_ICON_NONE = "none";
    public static final String BANNER_ICON_BOOK = "book";
    public static final String BANNER_ICON_MONOGRAM = "monogram";

    private static final String SVG_DATA_URI_PREFIX = "data:image/svg+xml;base64,";

    public String generateProjectBanner(
            String title,
            String subtitle,
            String tag,
            Map<String, String> colors,
            String linkUrl) {
        return generateProjectBanner(title, subtitle, tag, colors, linkUrl, BANNER_ICON_BOOK);
    }

    /**
     * {@code icon} is {@code none}, {@code book}, {@code monogram} or an SVG data URI
     * (a resolved badge icon). A missing value keeps the book; anything else draws no icon.
     */
    public String generateProjectBanner(
            String title,
            String subtitle,
            String tag,
            Map<String, String> colors,
            String linkUrl,
            String icon) {

        String titleColor = colors.getOrDefault("title_color", "762075");
        String textColor = colors.getOrDefault("text_color", "c9d1d9");
        String logoColor = colors.getOrDefault("logo_color", titleColor);
        String arrowColor = colors.getOrDefault("arrow_color", "39d353");
        String tagColor = colors.getOrDefault("tag_color", titleColor);
        String tagBgColor = colors.getOrDefault("tag_bg_color", titleColor);
        String tagBorderColor = colors.getOrDefault("tag_border_color", titleColor);

        int width = 800;
        int height = 280;

        double scale = 0.5;
        int iconOriginalSize = 216;
        double iconSize = iconOriginalSize * scale;
        double iconX = (width - iconSize) / 2;
        double iconY = 20;

        String iconPaths = """
                    <g fill="#%s">
                        <path d="M27.5 28c-2 2.2-2 3.6-2 63.2v61l2.6 2.2c2.3 2 4.2 2.4 13.5 2.9 22.5 1.2 43.8 9.3 56.7 21.5l3.7 3.6v-123l-2.8-4.5C88.8 38.7 66.1 27.5 41 26.3c-11-.5-11.6-.5-13.5 1.7m137.2-1c-20.2 3.4-39.4 14.6-47.9 27.9l-2.8 4.5v122.8l3.8-3.4c14-12.6 33.9-20.2 56.6-21.5 9.3-.5 11.2-.9 13.5-2.9l2.6-2.2v-61c0-71.9 1.3-65.3-12.4-65.1-4.7.1-10.8.5-13.4.9"/>
                        <path d="M4.4 53.2c-1.2.5-2.7 2.1-3.3 3.4C.3 58.4 0 77.9 0 121.9c0 62 0 62.9 2.1 65.5 2.5 3.2 4.4 3.3 19.7.4 9.8-1.9 15.3-2.2 33.7-2.3 14.9 0 23.9.4 27.8 1.3 3.2.8 6.1 1.2 6.3.9.3-.3-2.9-2.7-7.1-5.5-12-7.9-30.8-13.2-47.3-13.2-10-.1-18.8-6.2-21.1-14.7-.7-2.4-1.1-21.8-1.1-53.1V52l-3.2.1c-1.8 0-4.3.5-5.4 1.1m198.6 48c0 31.3-.4 50.7-1.1 53.1-2.3 8.5-11.1 14.6-21.1 14.7-16.5 0-35.3 5.3-47.3 13.2-4.2 2.8-7.4 5.2-7.1 5.5.2.3 3.1-.1 6.3-.9 3.9-.9 12.9-1.3 27.8-1.3 18.4.1 23.9.4 33.7 2.3 15.3 2.9 17.2 2.8 19.7-.4 2.1-2.6 2.1-3.5 2.1-65.5 0-43.9-.3-63.5-1.1-65.2-1.3-2.9-4.8-4.7-8.9-4.7h-3z"/>
                    </g>
                """
                .formatted(logoColor);

        String iconMarkup = bannerIconMarkup(icon, title, logoColor, iconX, iconY, iconSize, scale, iconPaths);
        boolean hasIcon = !iconMarkup.isEmpty();

        int titleY = hasIcon ? (int) (iconY + iconSize + 40) : 109;
        int subY = titleY + 25;
        int tagY = subY + 35;
        int tagWidth = estimateTextWidthBold(tag) + 40;
        int tagX = (width - tagWidth) / 2;
        String arrowPath = "M0 0 L12 12 L24 0";
        int arrowsY = tagY - 55;
        int leftArrowX = 130;
        int rightArrowX = width - 154;

        String arrowGroup = String.format("""
                <g class="arrow-group">
                    <path d="%s" class="arrow-anim" style="animation-delay: 0s" />
                    <path d="%s" class="arrow-anim" style="animation-delay: 0.15s" transform="translate(0, 14)" />
                    <path d="%s" class="arrow-anim" style="animation-delay: 0.30s" transform="translate(0, 28)" />
                    <path d="%s" class="arrow-anim" style="animation-delay: 0.45s" transform="translate(0, 42)" />
                    <path d="%s" class="arrow-anim" style="animation-delay: 0.60s" transform="translate(0, 56)" />
                </g>
                """, arrowPath, arrowPath, arrowPath, arrowPath, arrowPath);

        String content = String.format(java.util.Locale.US,
                """
                            <g class="fade-in">
                                %s
                                <text x="50%%" y="%d" text-anchor="middle" class="banner-title">%s</text>
                                <text x="50%%" y="%d" text-anchor="middle" class="banner-sub">%s</text>
                                <rect x="%d" y="%d" width="%d" height="26" rx="13" fill="#%s" fill-opacity="0.1" stroke="#%s" stroke-opacity="0.3" />
                                <text x="50%%" y="%d" text-anchor="middle" dominant-baseline="middle" class="banner-tag">%s</text>

                                <!-- Setas Esquerda -->
                                <g transform="translate(%d, %d)">
                                    %s
                                </g>

                                <!-- Setas Direita -->
                                <g transform="translate(%d, %d)">
                                    %s
                                </g>
                            </g>
                        """,
                iconMarkup,
                titleY, escapeHtml(title),
                subY, escapeHtml(subtitle),
                tagX, tagY, tagWidth, tagBgColor, tagBorderColor,
                tagY + 14, escapeHtml(tag),
                leftArrowX, arrowsY, arrowGroup,
                rightArrowX, arrowsY, arrowGroup);

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                .banner-title { font: 700 32px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; letter-spacing: -0.5px; }
                                .banner-sub { font: 400 18px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; opacity: 0.9; }
                                .banner-tag { font: 600 12px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; letter-spacing: 1.5px; text-transform: uppercase; }

                                .fade-in { animation: fadeIn 1.2s cubic-bezier(0.2, 0.8, 0.2, 1) forwards; opacity: 0; }
                                @keyframes fadeIn { from { opacity: 0; transform: translateY(15px); } to { opacity: 1; transform: translateY(0); } }

                                /* setas */
                                .arrow-anim {
                                    stroke: #%s;
                                    stroke-width: 4;
                                    stroke-linecap: round;
                                    stroke-linejoin: round;
                                    fill: none;
                                    opacity: 0;
                                    animation: arrowFade 2s infinite ease-in-out;
                                }

                                @keyframes arrowFade {
                                    0%% { opacity: 0; transform: translateY(-3px); }
                                    30%% { opacity: 1; transform: translateY(0); }
                                    100%% { opacity: 0; transform: translateY(3px); }
                                }
                            </style>
                            %s
                        </svg>
                        """,
                width, height, width, height,
                titleColor, textColor, tagColor, arrowColor,
                wrapWithLink(content, linkUrl));
    }

    private int statsCardHeight() {
        return Math.max(MIN_STATS_CARD_HEIGHT, statsCardHeight);
    }

    /**
     * Height shared by the stats and streak cards: the full height when at least one of them shows
     * the coding time badge, the compact one otherwise. Nothing inside the cards moves between the two.
     */
    public int statsCardHeight(boolean withBadge) {
        if (withBadge) return statsCardHeight();
        return Math.clamp(statsCardCompactHeight, MIN_STATS_CARD_COMPACT_HEIGHT, statsCardHeight());
    }

    private static boolean hasBadge(String text) {
        return text != null && !text.isEmpty();
    }

    // --- CARD DE ESTATÍSTICAS ---
    public String generateStatsCard(
            com.n33miaz.stats.service.GithubService.StatsData stats,
            Map<String, String> colors,
            boolean hideBorder,
            String timeText) {
        return generateStatsCard(stats, colors, hideBorder, timeText, statsCardHeight(hasBadge(timeText)));
    }

    public String generateStatsCard(
            com.n33miaz.stats.service.GithubService.StatsData stats,
            Map<String, String> colors,
            boolean hideBorder,
            String timeText,
            int height) {

        String titleColor = colors.getOrDefault("title_color", "2f80ed");
        String iconColor = colors.getOrDefault("icon_color", "4c71f2");
        String textColor = colors.getOrDefault("text_color", "434d58");
        String bgColor = colors.getOrDefault("bg_color", "fffefe");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");

        int width = 450;
        int paddingX = 25;
        int badgeY = height - STATS_BADGE_BOTTOM_OFFSET;
        // Bounded so that rows never overlap each other or reach the coding time badge; always measured
        // against the full height, so the rows keep their place when the card is compact.
        int fullBadgeY = statsCardHeight() - STATS_BADGE_BOTTOM_OFFSET;
        int maxRowSpacing = (fullBadgeY - 1 - STATS_ROW_BOTTOM - STATS_FIRST_ROW_Y) / (STATS_ROW_COUNT - 1);
        int lineHeight = Math.clamp(statsRowSpacing, STATS_ROW_BOTTOM - STATS_ROW_TOP, maxRowSpacing);

        // Ícones
        String iconCommits = "M1.643 3.143L.427 1.927A.25.25 0 000 2.104V5.75c0 .138.112.25.25.25h3.646a.25.25 0 00.177-.427L2.715 4.215a6.5 6.5 0 11-1.18 4.458.75.75 0 10-1.493.154 8.001 8.001 0 101.6-5.684zM7.75 4a.75.75 0 01.75.75v2.992l2.028.812a.75.75 0 01-.557 1.392l-2.5-1A.75.75 0 017 8.25v-3.5A.75.75 0 017.75 4z";
        String iconPRs = "M7.177 3.073L9.573.677A.25.25 0 0110 .854v4.792a.25.25 0 01-.427.177L7.177 3.427a.25.25 0 010-.354zM3.75 2.5a.75.75 0 100 1.5.75.75 0 000-1.5zm-2.25.75a2.25 2.25 0 113 2.122v5.256a2.251 2.251 0 11-1.5 0V5.372A2.25 2.25 0 011.5 3.25zM11 2.5h-1V4h1a1 1 0 011 1v5.628a2.251 2.251 0 101.5 0V5A2.5 2.5 0 0011 2.5zm1 10.25a.75.75 0 111.5 0 .75.75 0 01-1.5 0zM3.75 12a.75.75 0 100 1.5.75.75 0 000-1.5z";
        String iconIssues = "M8 1.5a6.5 6.5 0 100 13 6.5 6.5 0 000-13zM0 8a8 8 0 1116 0A8 8 0 010 8zm9 3a1 1 0 11-2 0 1 1 0 012 0zm-.25-6.25a.75.75 0 00-1.5 0v3.5a.75.75 0 001.5 0v-3.5z";
        String iconContributedTo = "M2 2.5A2.5 2.5 0 014.5 0h8.75a.75.75 0 01.75.75v12.5a.75.75 0 01-.75.75h-2.5a.75.75 0 110-1.5h1.75v-2h-8a1 1 0 00-.714 1.7.75.75 0 01-1.072 1.05A2.495 2.495 0 012 11.5v-9zm10.5-1V9h-8c-.356 0-.694.074-1 .208V2.5a1 1 0 011-1h8z";
        String iconContribs = "M2 2.5A2.5 2.5 0 014.5 0h8.75a.75.75 0 01.75.75v12.5a.75.75 0 01-.75.75h-2.5a.75.75 0 110-1.5h1.75v-2h-8a1 1 0 00-.714 1.7.75.75 0 01-1.072 1.05A2.495 2.495 0 012 11.5v-9zm10.5-1V9h-8c-.356 0-.694.074-1 .208V2.5a1 1 0 011-1h8zM5 12.25v3.25a.25.25 0 00.4.2l1.45-1.087a.25.25 0 01.3 0L8.6 15.7a.25.25 0 00.4-.2v-3.25a.25.25 0 00-.25-.25h-3.5a.25.25 0 00-.25.25z";

        StringBuilder rowsSvg = new StringBuilder();
        int currentY = STATS_FIRST_ROW_Y;

        // Gera as linhas
        rowsSvg.append(createStatRow(0, currentY, iconCommits, "Total Commits", String.valueOf(stats.commits()),
                iconColor, textColor));
        currentY += lineHeight;
        rowsSvg.append(createStatRow(0, currentY, iconContribs, "Total Contributions",
                kFormatter(stats.totalContributions()), iconColor, textColor));
        currentY += lineHeight;
        rowsSvg.append(createStatRow(0, currentY, iconContributedTo, "Contributed to",
                kFormatter(stats.contributedTo()), iconColor, textColor));
        currentY += lineHeight;
        rowsSvg.append(createStatRow(0, currentY, iconPRs, "Total Pull Requests", kFormatter(stats.prs()), iconColor,
                textColor));
        currentY += lineHeight;
        rowsSvg.append(createStatRow(0, currentY, iconIssues, "Total Issues", kFormatter(stats.issues()), iconColor,
                textColor));

        // Rank
        int blockTop = STATS_FIRST_ROW_Y + STATS_ROW_TOP;
        int blockBottom = currentY + STATS_ROW_BOTTOM;
        double ringX = width - paddingX - STATS_RANK_COLUMN_WIDTH / 2.0;
        double ringY = (blockTop + blockBottom) / 2.0;
        double radius = Math.clamp((blockBottom - blockTop) * statsRingRatio,
                0.0, (STATS_RANK_COLUMN_WIDTH - STATS_RING_STROKE) / 2.0);
        double circumference = Math.PI * (radius * 2);
        double rankPercent = stats.rank().percentile();
        double strokeOffset = ((100 - rankPercent) / 100) * circumference;
        String ringColor = colors.getOrDefault("ring", titleColor);
        String rankColor = colors.getOrDefault("rank_color", textColor);
        String badgeColor = colors.getOrDefault("badge_color", "39d353");

        // Badge de tempo
        String timeBadgeSvg = "";
        if (timeText != null && !timeText.isEmpty()) {
            timeBadgeSvg = String.format(
                    """
                            <g transform="translate(%d, %d)">
                                <rect x="-60" y="0" width="120" height="22" rx="11" fill="#%s" fill-opacity="0.15"/>
                                <text x="0" y="15" text-anchor="middle" font-size="11" font-weight="600" fill="#%s">%s</text>
                            </g>
                            """,
                    width / 2, badgeY, badgeColor, badgeColor, escapeHtml(timeText));
        }

        String commonCss = getCommonStyles(colors);

        return String.format(java.util.Locale.US, """
                <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <style>
                        %s
                        .rank-text { font: 800 24px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; dominant-baseline: central; text-anchor: middle; }
                        .rank-circle {
                            stroke-dasharray: %.2f;
                            stroke-dashoffset: %.2f;
                            animation: animateRank 1s ease-in-out forwards 0.5s;
                        }
                        @keyframes animateRank { to { stroke-dashoffset: %.2f; } }
                    </style>

                    <rect x="0.5" y="0.5" rx="10" height="%d" width="%d" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                    <!-- Stats -->
                    <g transform="translate(%d, 0)">
                        %s
                    </g>

                    <!-- Rank -->
                    <g class="fade-in d-4">
                        <circle cx="%.2f" cy="%.2f" r="%.2f" fill="none" stroke="#%s" stroke-width="%d" opacity="0.2" />
                        <circle cx="%.2f" cy="%.2f" r="%.2f" fill="none" stroke="#%s" stroke-width="%d" class="rank-circle" stroke-linecap="round" transform="rotate(-90 %.2f %.2f)" />
                        <text x="%.2f" y="%.2f" class="rank-text">%s</text>
                    </g>

                    <!-- Tempo Total -->
                    <g class="fade-in d-5">
                        %s
                    </g>
                </svg>
                """,
                width, height, width, height,
                commonCss, rankColor, circumference, circumference, strokeOffset,
                height - 1, width - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                paddingX,
                rowsSvg.toString(),
                ringX, ringY, radius, ringColor, STATS_RING_STROKE,
                ringX, ringY, radius, ringColor, STATS_RING_STROKE, ringX, ringY,
                ringX, ringY, stats.rank().level(),
                timeBadgeSvg);
    }

    private String createStatRow(int x, int y, String iconPath, String label, String valueStr, String iconColor,
            String textColor) {
        int delayIndex = (y / 28) + 1;

        return """
                <g transform="translate(%d, %d)">
                    <g class="fade-in delay-%d">
                        <svg class="icon" x="0" y="-10" viewBox="0 0 16 16" width="16" height="16">
                            <path fill-rule="evenodd" d="%s"/>
                        </svg>
                        <text x="25" y="3" class="stat-label">%s:</text>
                        <text x="200" y="3" class="stat-value">%s</text>
                    </g>
                </g>
                """.formatted(x, y, delayIndex, iconPath, label, valueStr);
    }

    // --- CARD DE STREAK (GitHub + WakaTime) ---
    public String generateStreakCard(
            com.n33miaz.stats.dto.StreakStatsDto stats,
            Map<String, String> colors,
            boolean hideBorder,
            String timeCoded) {
        return generateStreakCard(stats, colors, hideBorder, timeCoded, LocalTime.now(clock));
    }

    public String generateStreakCard(
            com.n33miaz.stats.dto.StreakStatsDto stats,
            Map<String, String> colors,
            boolean hideBorder,
            String timeCoded,
            LocalTime localTime) {
        return generateStreakCard(stats, colors, hideBorder, timeCoded, localTime, statsCardHeight(hasBadge(timeCoded)));
    }

    public String generateStreakCard(
            com.n33miaz.stats.dto.StreakStatsDto stats,
            Map<String, String> colors,
            boolean hideBorder,
            String timeCoded,
            LocalTime localTime,
            int height) {
        String titleColor = colors.getOrDefault("title_color", "2f80ed");
        String ringColor = colors.getOrDefault("ring", titleColor);
        String fireColor = colors.getOrDefault("fire", titleColor);
        String currStreakNumColor = colors.getOrDefault("currStreakNum", titleColor);
        String sideNumsColor = colors.getOrDefault("sideNums", titleColor);
        String textColor = colors.getOrDefault("text_color", "434d58");
        String sideLabelsColor = colors.getOrDefault("sideLabels", textColor);
        String datesColor = colors.getOrDefault("dates", textColor);
        String bgColor = colors.getOrDefault("bg_color", "fffefe");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");

        String badgeColor = colors.getOrDefault("badge_color", "39d353");
        String dividerColor = colors.getOrDefault("divider_color", textColor);
        String fireBgColor = colors.getOrDefault("fire_bg_color", bgColor);

        int width = 450;
        int col1X = 75, col2X = 225, col3X = 375;
        int centerY = 75, radius = 38;

        // Progresso do dia
        int totalMinutes = localTime.getHour() * 60 + localTime.getMinute();
        double dayProgress = (double) totalMinutes / 1440.0;
        double circumference = 2 * Math.PI * radius;
        double strokeDashOffset = circumference * (1 - dayProgress);

        String fireIcon = "M 8.5 2.5 c 0 0 -2 2 -2 4.5 c 0 1.5 1 2.5 1 2.5 c 0 0 -2 -0.5 -3 -3 c -0.5 1 -1 2.5 -0.5 4 c 0.5 2 2.5 3.5 5 3 c 2 -0.5 3 -2.5 2.5 -4.5 c -0.5 -1.5 -2 -2.5 -3 -2.5 c 0 0 1 -0.5 1.5 -1 c 0.5 -0.5 0.5 -1.5 0.5 -1.5 c 0 0 -1 0 -2 -1.5 Z";

        String timeBadgeSvg = "";
        if (timeCoded != null && !timeCoded.isEmpty()) {
            timeBadgeSvg = String.format(
                    """
                            <g transform="translate(%d, %d)">
                                <rect x="-50" y="0" width="100" height="22" rx="11" fill="#%s" fill-opacity="0.15"/>
                                <text x="0" y="15" text-anchor="middle" font-size="11" font-weight="600" fill="#%s">%s</text>
                            </g>
                            """,
                    col2X, height - 35, badgeColor, badgeColor, escapeHtml(timeCoded));
        }

        String commonCss = getCommonStyles(colors);

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                %s
                                .big-stat { font: 700 30px 'Segoe UI', Ubuntu, Sans-Serif; }
                                .stat-dte { font: 400 12px 'Segoe UI', Ubuntu, Sans-Serif; }

                                .fire-anim { animation: firePulse 3s ease-in-out infinite; transform-origin: center; transform-box: fill-box; }
                                @keyframes firePulse { 0%% { opacity: 0.7; transform: scale(1); } 50%% { opacity: 1; transform: scale(1.2); } 100%% { opacity: 0.7; transform: scale(1); } }

                                .progress-ring { stroke-dasharray: %f; stroke-dashoffset: %f; transition: stroke-dashoffset 1s ease-in-out; transform: rotate(-90deg); transform-origin: %dpx %dpx; }
                            </style>

                            <rect x="0.5" y="0.5" rx="10" height="%d" width="%d" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                            <!-- ESQUERDA -->
                            <g class="fade-in d-1">
                                <text x="%d" y="82" text-anchor="middle" class="big-stat" fill="#%s">%s</text>
                                <text x="%d" y="115" text-anchor="middle" class="stat-label" fill="#%s">Commits</text>
                                <text x="%d" y="135" text-anchor="middle" class="stat-dte" fill="#%s" opacity="0.8">Current Year</text>
                            </g>

                            <line x1="150" y1="40" x2="150" y2="165" stroke="#%s" stroke-width="1" stroke-opacity="0.2" />

                            <!-- MEIO -->
                            <g class="fade-in d-2">
                                <circle cx="%d" cy="%d" r="%d" fill="none" stroke="#%s" stroke-width="4" stroke-opacity="0.2" />
                                <circle cx="%d" cy="%d" r="%d" fill="none" stroke="#%s" stroke-width="4" stroke-linecap="round" class="progress-ring"/>

                                <text x="%d" y="%d" text-anchor="middle" class="big-stat" fill="#%s">%d</text>

                                <g transform="translate(%d, %d)">
                                    <circle cx="0" cy="0" r="14" fill="#%s" />
                                    <g transform="translate(-12, -13) scale(1.5)">
                                        <path d="%s" fill="#%s" class="fire-anim" />
                                    </g>
                                </g>

                                <text x="%d" y="%d" text-anchor="middle" class="stat-label" fill="#%s">Current Streak</text>
                                <text x="%d" y="%d" text-anchor="middle" class="stat-dte" fill="#%s" opacity="0.8">%s</text>
                            </g>

                            <line x1="300" y1="40" x2="300" y2="165" stroke="#%s" stroke-width="1" stroke-opacity="0.2" />

                            <!-- DIREITA -->
                            <g class="fade-in d-3">
                                <text x="%d" y="82" text-anchor="middle" class="big-stat" fill="#%s">%d</text>
                                <text x="%d" y="115" text-anchor="middle" class="stat-label" fill="#%s">Longest Streak</text>
                                <text x="%d" y="135" text-anchor="middle" class="stat-dte" fill="#%s" opacity="0.8">%s</text>
                            </g>

                            <g class="fade-in d-4">
                                %s
                            </g>
                        </svg>
                        """,
                width, height, width, height,
                commonCss,
                circumference, strokeDashOffset, col2X, centerY,
                height - 1, width - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                col1X, sideNumsColor, kFormatter(stats.currentYearCommits()),
                col1X, sideLabelsColor,
                col1X, datesColor,
                dividerColor,
                col2X, centerY, radius, ringColor,
                col2X, centerY, radius, ringColor,
                col2X, centerY + 10, currStreakNumColor, stats.currentStreak(),
                col2X, centerY - radius, fireBgColor, fireIcon, fireColor,
                col2X, centerY + 68, sideLabelsColor,
                col2X, centerY + 88, datesColor, stats.currentStreakRange(),
                dividerColor,
                col3X, sideNumsColor, stats.longestStreak(),
                col3X, sideLabelsColor,
                col3X, datesColor, stats.longestStreakRange(),
                timeBadgeSvg);
    }

    // --- STATÍSTICAS DE LINGUAGENS (Github + Wakatime) ---
    public String generateLanguageCard(
            List<com.n33miaz.stats.service.GithubService.LanguageStat> ghLangs,
            com.n33miaz.stats.dto.WakaTimeStatsResponse.Data wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String linkUrl,
            WeeklyFocus.Mode focus,
            java.util.Set<String> handedOver) {
        return generateLanguageCard(ghLangs, wakaData, colors, hideBorder, linkUrl, focus, handedOver,
                WeeklyFocus.DEFAULT_TOP);
    }

    public String generateLanguageCard(
            List<com.n33miaz.stats.service.GithubService.LanguageStat> ghLangs,
            com.n33miaz.stats.dto.WakaTimeStatsResponse.Data wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String linkUrl,
            WeeklyFocus.Mode focus,
            java.util.Set<String> handedOver,
            int focusTop) {
        return generateLanguageCard(ghLangs, wakaData, colors, hideBorder, linkUrl, focus, handedOver, focusTop,
                Map.of());
    }

    public String generateLanguageCard(
            List<com.n33miaz.stats.service.GithubService.LanguageStat> ghLangs,
            com.n33miaz.stats.dto.WakaTimeStatsResponse.Data wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String linkUrl,
            WeeklyFocus.Mode focus,
            java.util.Set<String> handedOver,
            int focusTop,
            Map<String, Long> codeBytes) {

        String titleColor = colors.getOrDefault("title_color", "762075");
        String textColor = colors.getOrDefault("text_color", "c9d1d9");
        String bgColor = colors.getOrDefault("bg_color", "0d1117");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");

        String centerColor = colors.getOrDefault("value_color", titleColor);
        String centerLabelColor = colors.getOrDefault("label_color", textColor);
        String dividerColor = colors.getOrDefault("divider_color", textColor);
        String[] ghOverrides = colors.getOrDefault("lang_colors", "").split(",", -1);
        String[] focusOverrides = colors.getOrDefault("focus_colors", "").split(",", -1);

        int width = 800;
        int height = 215;
        double radius = 50;
        double strokeWidth = 22;
        double centerY = (height / 2.0) + 10;
        double halfWidth = width / 2.0;
        double leftTitleX = halfWidth / 2.0;
        double rightTitleX = halfWidth + (halfWidth / 2.0);
        double donutOffset = 110;
        double leftDonutX = donutOffset;
        double leftLegendX = 220;
        double rightDonutX = halfWidth + donutOffset;
        double rightLegendX = halfWidth + 190;

        // Filtros + normalização
        var ignoredGh = java.util.Set.of("Jupyter Notebook", "CSS", "HTML", "SCSS", "Makefile");

        // GitHub — aplica aliases (CSHTML/Razor → C#, TSX → TypeScript etc.) e agrega
        var ghAggregated = aggregateGhWithAliases(ghLangs, ignoredGh);
        var filteredGh = ghAggregated.stream()
                .sorted((a, b) -> Long.compare(b.size(), a.size()))
                .limit(6).toList();
        long totalSizeGh = Math.max(
                filteredGh.stream().mapToLong(com.n33miaz.stats.service.GithubService.LanguageStat::size).sum(), 1);

        StringBuilder ghDonutSvg = new StringBuilder();
        StringBuilder ghLegendSvg = new StringBuilder();
        double startAngleGh = 0;
        int delayGh = 0;
        int legendY_Gh = (int) (centerY - ((filteredGh.size() * 22) / 2)) + 5;

        for (int i = 0; i < filteredGh.size(); i++) {
            var lang = filteredGh.get(i);
            String color = colorAt(ghOverrides, i, lang.color());
            double percent = (lang.size() * 100.0) / totalSizeGh;
            double segmentAngle = (percent / 100.0) * 360.0;
            if (segmentAngle > 0) {
                String path = describeArc(leftDonutX, centerY, radius, startAngleGh, startAngleGh + segmentAngle);
                ghDonutSvg.append(String.format(java.util.Locale.US,
                        "<path d='%s' fill='none' stroke='%s' stroke-width='%.1f' class='donut-segment' style='animation-delay: %dms;' />",
                        path, escapeHtml(color), strokeWidth, delayGh));
                startAngleGh += segmentAngle;
                delayGh += 450;
            }
            ghLegendSvg.append(String.format(java.util.Locale.US, """
                        <g transform="translate(%.1f, %d)">
                            <rect width="10" height="10" rx="3" fill="%s" />
                            <text x="18" y="9" class="stat-label" style="font-size: 12px">%s</text>
                            <text x="130" y="9" class="desc" text-anchor="end" style="font-size: 11px">%.1f%%</text>
                        </g>
                    """, leftLegendX, legendY_Gh, escapeHtml(color), escapeHtml(truncate(lang.name(), 12)), percent));
            legendY_Gh += 22;
        }

        // WakaTime: aliases, redistribution and focus mode
        List<com.n33miaz.stats.dto.WakaTimeStatsResponse.Item> filteredWaka =
                WeeklyFocus.compute(wakaData, handedOver, focus, focusTop, codeBytes);
        double totalPercentWaka = Math.max(
                filteredWaka.stream().mapToDouble(com.n33miaz.stats.dto.WakaTimeStatsResponse.Item::percent).sum(), 1);

        StringBuilder wakaDonutSvg = new StringBuilder();
        StringBuilder wakaLegendSvg = new StringBuilder();
        double startAngleWaka = 0;
        int delayWaka = 0;
        int legendY_Waka = (int) (centerY - ((filteredWaka.size() * 22) / 2)) + 5;

        for (int i = 0; i < filteredWaka.size(); i++) {
            var item = filteredWaka.get(i);
            double normalizedPercent = (item.percent() / totalPercentWaka) * 100.0;
            double segmentAngle = (normalizedPercent / 100.0) * 360.0;
            String color = colorAt(focusOverrides, i, "#" + getLangColor(item.name()));
            if (segmentAngle > 0) {
                String path = describeArc(rightDonutX, centerY, radius, startAngleWaka, startAngleWaka + segmentAngle);
                wakaDonutSvg.append(String.format(java.util.Locale.US,
                        "<path d='%s' fill='none' stroke='%s' stroke-width='%.1f' class='donut-segment' style='animation-delay: %dms;' />",
                        path, color, strokeWidth, delayWaka));
                startAngleWaka += segmentAngle;
                delayWaka += 450;
            }
            wakaLegendSvg.append(String.format(java.util.Locale.US, """
                        <g transform="translate(%.1f, %d)">
                            <rect width="10" height="10" rx="3" fill="%s" />
                            <text x="18" y="9" class="stat-label" style="font-size: 12px">%s</text>
                            <text x="160" y="9" class="desc" text-anchor="end" style="font-size: 11px">%s</text>
                        </g>
                    """, rightLegendX, legendY_Waka, color, escapeHtml(truncate(item.name(), 12)), escapeHtml(item.text())));
            legendY_Waka += 22;
        }
        if (filteredWaka.isEmpty()) {
            wakaLegendSvg
                    .append(String.format("<text x='%.1f' y='%.1f' text-anchor='middle' class='desc'>No Data</text>",
                            rightLegendX + 50, centerY));
        }

        String commonCss = getCommonStyles(colors);

        // Conteúdo interno
        String content = String.format(java.util.Locale.US,
                """
                            <rect x="0.5" y="0.5" rx="10" height="%d" width="%d" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                            <g class="fade-in d-1">
                                <text x="%.1f" y="30" text-anchor="middle" class="header" style="font-size: 16px">Most Used</text>
                                <text x="%.1f" y="30" text-anchor="middle" class="header" style="font-size: 16px">Weekly Focus</text>
                            </g>

                            <line x1="%.1f" y1="45" x2="%.1f" y2="%d" stroke="#%s" stroke-width="1" stroke-opacity="0.2" />

                            <!-- ESQUERDA -->
                            <g class="fade-in d-2">
                                %s
                                <text x="%.1f" y="%.1f" text-anchor="middle" dominant-baseline="middle" class="center-txt">%d</text>
                                <text x="%.1f" y="%.1f" text-anchor="middle" class="center-lbl">Langs</text>
                                %s
                            </g>

                            <!-- DIREITA -->
                            <g class="fade-in d-3">
                                %s
                                <text x="%.1f" y="%.1f" text-anchor="middle" dominant-baseline="middle" class="center-txt">%d</text>
                                <text x="%.1f" y="%.1f" text-anchor="middle" class="center-lbl">Langs</text>
                                %s
                            </g>
                        """,
                height - 1, width - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                leftTitleX, rightTitleX,
                halfWidth, halfWidth, height - 25, dividerColor,
                ghDonutSvg.toString(),
                leftDonutX, centerY - 5, filteredGh.size(),
                leftDonutX, centerY + 12,
                ghLegendSvg.toString(),
                wakaDonutSvg.toString(),
                rightDonutX, centerY - 5, filteredWaka.size(),
                rightDonutX, centerY + 12,
                wakaLegendSvg.toString());

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                %s
                                .donut-segment { opacity: 0; animation: fadeIn 1s ease-out forwards; }
                                .center-txt { font: 700 18px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                                .center-lbl { font: 600 10px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; opacity: 0.8; }
                                @keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }
                            </style>
                            %s
                        </svg>
                        """,
                width, height, width, height,
                commonCss, centerColor, centerLabelColor,
                wrapWithLink(content, linkUrl));
    }

    // --- GRÁFICO DE CONTRIBUIÇÃO (GitHub + WakaTime) ---
    public String generateContributionGraph(
            com.n33miaz.stats.dto.GithubContributionResponse githubData,
            com.n33miaz.stats.dto.WakaTimeSummaryResponse wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String username,
            int days) {
        return generateContributionGraph(githubData, wakaData, colors, hideBorder, username, days, LocalDate.now(clock),
                true);
    }

    /** With {@code showHours} off the coding hours line, points, axis and legend are left out. */
    public String generateContributionGraph(
            com.n33miaz.stats.dto.GithubContributionResponse githubData,
            com.n33miaz.stats.dto.WakaTimeSummaryResponse wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String username,
            int days,
            boolean showHours) {
        return generateContributionGraph(githubData, wakaData, colors, hideBorder, username, days, LocalDate.now(clock),
                showHours);
    }

    public String generateContributionGraph(
            com.n33miaz.stats.dto.GithubContributionResponse githubData,
            com.n33miaz.stats.dto.WakaTimeSummaryResponse wakaData,
            Map<String, String> colors,
            boolean hideBorder,
            String username,
            int days,
            LocalDate end,
            boolean showHours) {
        // Cores e Estilos Comuns
        String commonCss = getCommonStyles(colors);
        String titleColor = colors.getOrDefault("title_color", "762075");
        String textColor = colors.getOrDefault("text_color", "c9d1d9");
        String bgColor = colors.getOrDefault("bg_color", "0d1117");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");
        String wakaColor = colors.getOrDefault("hours_color", "39d353");
        String commitsColor = colors.getOrDefault("commits_color", titleColor);
        String gridColor = colors.getOrDefault("grid_color", titleColor);
        String overlapColor = colors.getOrDefault("overlap_point_color", "ffffff");

        // Dados
        List<DailyStat> stats = mergeData(githubData, wakaData, days, end);
        int labelStep = axisLabelStep(stats.size());
        String graphTitle = days == 7 ? "Weekly Activity" : "Last " + days + " Days Activity";
        int steps = 4;
        int maxCommits = niceCommitAxis(stats.stream().mapToInt(DailyStat::commits).max().orElse(0), steps);
        double maxSeconds = niceHoursAxis(stats.stream().mapToDouble(DailyStat::seconds).max().orElse(0), steps);

        // Layout
        int width = 800;
        int height = 300;
        int padTop = 60, padBottom = 50, padLeft = 60, padRight = 60;
        int graphHeight = height - padTop - padBottom;
        int graphWidth = width - padLeft - padRight;
        double stepX = (double) graphWidth / (stats.size() - 1);
        double hitRadius = Math.min(15, stepX / 2);

        // Grid e Labels
        StringBuilder gridSvg = new StringBuilder();
        StringBuilder labelsSvg = new StringBuilder();
        for (int i = 0; i <= steps; i++) {
            double ratio = (double) i / steps;
            int y = padTop + graphHeight - (int) (graphHeight * ratio);
            gridSvg.append(String.format(java.util.Locale.US, "<line x1='%d' y1='%d' x2='%d' y2='%d' class='grid' />",
                    padLeft, y, width - padRight, y));
            labelsSvg.append(String.format(java.util.Locale.US,
                    "<text x='%d' y='%d' text-anchor='end' class='axis-text'>%d</text>", padLeft - 10, y + 4,
                    (int) (maxCommits * ratio)));
            if (showHours) {
                labelsSvg.append(String.format(java.util.Locale.US,
                        "<text x='%d' y='%d' text-anchor='start' class='axis-text'>%s</text>", width - padRight + 10,
                        y + 4, formatDurationShort((long) (maxSeconds * ratio))));
            }
        }

        // Pontos e Tooltips
        List<Point> commitPoints = new ArrayList<>();
        List<Point> wakaPoints = new ArrayList<>();
        StringBuilder xAxisSvg = new StringBuilder();
        StringBuilder pointsAndTooltipsSvg = new StringBuilder();

        // Configuração da Animação
        double totalAnimationDuration = 5;
        double delayOffset = 0.2;

        for (int i = 0; i < stats.size(); i++) {
            DailyStat stat = stats.get(i);
            double x = padLeft + (i * stepX);
            double yCommits = padTop + graphHeight - ((double) stat.commits / maxCommits * graphHeight);
            double yWaka = padTop + graphHeight - (stat.seconds / maxSeconds * graphHeight);

            commitPoints.add(new Point(x, yCommits));
            wakaPoints.add(new Point(x, yWaka));

            // Grid Vertical
            boolean showLabel = i == stats.size() - 1
                    || (i % labelStep == 0 && stats.size() - 1 - i >= labelStep);
            if (showLabel && i > 0 && i < stats.size() - 1) {
                gridSvg.append(String.format(java.util.Locale.US,
                        "<line x1='%.2f' y1='%d' x2='%.2f' y2='%d' class='grid' />", x, padTop, x, height - padBottom));
            }
            // Eixo X
            if (showLabel) {
                String textAnchor = (i == 0) ? "start" : (i == stats.size() - 1) ? "end" : "middle";
                xAxisSvg.append(String.format(java.util.Locale.US,
                        "<text x='%.2f' y='%d' text-anchor='%s' class='axis-text'>%s</text>", x, height - 15,
                        textAnchor, formatDateDDMM(stat.date)));
            }

            // Delay progressivo
            double pointDelay = delayOffset + ((double) i / (stats.size() - 1)) * totalAnimationDuration;

            // Geração dos Pontos
            String dateFormatted = formatDateDDMM(stat.date);
            String timeTooltip = formatDurationFull((long) stat.seconds);
            String tooltipAnchor = (i == 0) ? "start" : (i == stats.size() - 1) ? "end" : "middle";
            boolean overlap = Math.abs(yCommits - yWaka) < 12;
            boolean hasWaka = showHours && stat.seconds > 0;

            if (overlap && hasWaka) {
                pointsAndTooltipsSvg.append(generateInteractivePoint(x, yCommits, overlapColor, bgColor, titleColor,
                        wakaColor, stat.commits, timeTooltip, dateFormatted, tooltipAnchor, true, pointDelay, hitRadius));
            } else {
                if (hasWaka) {
                    pointsAndTooltipsSvg.append(generateInteractivePoint(x, yWaka, wakaColor, bgColor, null, wakaColor,
                            -1, timeTooltip, dateFormatted, tooltipAnchor, false, pointDelay, hitRadius));
                }
                pointsAndTooltipsSvg.append(generateInteractivePoint(x, yCommits, commitsColor, bgColor, titleColor, null,
                        stat.commits, null, dateFormatted, tooltipAnchor, false, pointDelay, hitRadius));
            }
        }

        String commitsLinePath = buildSmoothPath(commitPoints, false, 0, 0, 0);
        String commitsAreaPath = buildSmoothPath(commitPoints, true, height - padBottom, padLeft, width - padRight);
        // The commits legend moves right when it is the only one
        int legendX = showHours ? width - padRight - 170 : width - padRight - 75;
        String hoursLegend = "";
        String hoursLine = "";
        if (showHours) {
            // Leading line breaks and indentation continue the surrounding template
            hoursLegend = String.format(java.util.Locale.US,
                    "\n            <rect x=\"80\" y=\"-8\" width=\"10\" height=\"10\" rx=\"2\" fill=\"#%s\" />"
                            + "\n            <text x=\"95\" y=\"1\" class=\"legend\" fill=\"#%s\">Coding Time</text>",
                    wakaColor, textColor);
            hoursLine = String.format(java.util.Locale.US,
                    "\n    <path d=\"%s\" fill=\"none\" stroke=\"#%s\" stroke-width=\"2\" stroke-linecap=\"round\" "
                            + "stroke-linejoin=\"round\" class=\"line-path\"/>",
                    buildSmoothPath(wakaPoints, false, 0, 0, 0), wakaColor);
        }

        return String.format(java.util.Locale.US,
                """
                        <svg width="%d" height="%d" viewBox="0 0 %d %d" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                %s
                                .axis-text { font: 400 11px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; opacity: 0.7; }
                                .legend { font: 600 12px 'Segoe UI', Ubuntu, Sans-Serif; }
                                .grid { stroke: #%s; stroke-width: 1; stroke-opacity: 0.3; stroke-dasharray: 2px; }

                                /* Animações */
                                .line-path { stroke-dasharray: 5000; stroke-dashoffset: 5000; animation: dash %.1fs linear forwards; animation-delay: 0.2s; }
                                .area-path { opacity: 0; animation: fadeInArea 1.5s ease-out forwards 0.5s; }
                                .point-anim { opacity: 0; transform-origin: center; transform-box: fill-box; animation: popIn 0.5s cubic-bezier(0.175, 0.885, 0.32, 1.275) forwards; }

                                @keyframes dash { to { stroke-dashoffset: 0; } }
                                @keyframes fadeInArea { to { opacity: 1; } }
                                @keyframes popIn { from { opacity: 0; transform: scale(0); } to { opacity: 1; transform: scale(1); } }

                                /* Tooltip */
                                .point-group { cursor: pointer; }
                                .tooltip-container { opacity: 0; transition: opacity 0.2s ease-in-out; pointer-events: none; }
                                .point-group:hover .tooltip-container { opacity: 1; }
                                .point-group:hover .visible-point { stroke-width: 4px; filter: drop-shadow(0 0 5px rgba(0,0,0,0.5)); }
                                .tooltip-box { fill: #%s; stroke: #%s; stroke-width: 1px; rx: 4; filter: drop-shadow(0 4px 6px rgba(0,0,0,0.3)); }
                                .tooltip-header { font: 600 11px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                                .tooltip-text { font: 400 10px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                            </style>

                            <rect x="0.5" y="0.5" rx="10" height="%d" width="%d" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                            <!-- EMPILHAMENTO -->
                            <g transform="translate(%d, 40)">
                                <text x="0" y="0" class="header fade-in d-1">%s</text>
                            </g>

                            <!-- LEGENDA -->
                            <g transform="translate(%d, 40)">
                                <g class="fade-in d-1">
                                    <rect x="-55" y="-8" width="10" height="10" rx="2" fill="#%s" />
                                    <text x="-40" y="1" class="legend" fill="#%s">My Profile Commits</text>%s
                                </g>
                            </g>

                            <g class="fade-in d-2">
                                %s %s %s
                            </g>

                            <defs>
                                <linearGradient id="gradCommits" x1="0" y1="0" x2="0" y2="1">
                                    <stop offset="0%%" stop-color="#%s" stop-opacity="0.2"/>
                                    <stop offset="100%%" stop-color="#%s" stop-opacity="0"/>
                                </linearGradient>
                            </defs>

                            <path d="%s" fill="url(#gradCommits)" class="area-path" />%s
                            <path d="%s" fill="none" stroke="#%s" stroke-width="4" stroke-linecap="round" stroke-linejoin="round" class="line-path"/>

                            %s
                        </svg>
                        """,
                width, height, width, height,
                commonCss, textColor, gridColor,
                totalAnimationDuration,
                colors.getOrDefault("tooltip_bg_color", "0d1117"),
                colors.getOrDefault("tooltip_border_color", "30363d"),
                colors.getOrDefault("tooltip_date_color", "c9d1d9"),
                colors.getOrDefault("tooltip_text_color", "8b949e"),
                height - 1, width - 1, bgColor, borderColor, hideBorder ? "0" : "1",
                padLeft, graphTitle, legendX,
                commitsColor, textColor, hoursLegend,
                gridSvg, labelsSvg, xAxisSvg,
                commitsColor, commitsColor,
                commitsAreaPath, hoursLine, commitsLinePath, commitsColor,
                pointsAndTooltipsSvg);
    }

    /** Top of the commits axis: {@code steps} equal round steps (1, 2, 2.5 or 5 times a power of ten) above the peak. */
    static int niceCommitAxis(int peak, int steps) {
        double raw = Math.max(peak, 5) / (double) steps;
        double magnitude = Math.pow(10, Math.floor(Math.log10(raw)));
        double step = magnitude;
        for (double factor : new double[] { 1, 2, 2.5, 5, 10 }) {
            step = factor * magnitude;
            if (step >= raw && (step == Math.rint(step))) break;
        }
        return (int) Math.max(steps, Math.round(Math.ceil(step) * steps));
    }

    /** Top of the coding time axis: {@code steps} equal steps of 15 or 30 minutes or whole hours above the peak. */
    static double niceHoursAxis(double peakSeconds, int steps) {
        double raw = Math.max(peakSeconds, 3600.0) / steps;
        long[] candidates = { 900, 1800, 3600, 7200, 10800, 14400, 21600, 28800, 43200 };
        for (long step : candidates) {
            if (step >= raw) return step * (double) steps;
        }
        return Math.ceil(raw / 3600.0) * 3600.0 * steps;
    }

    // --- DASHBOARD DE MÚSICA ---
    public String generateMusicDashboard(MusicDashboardData data, java.util.Map<String, String> colors,
            boolean hideBorder, String periodText, String linkUrl) {

        String titleColor = colors.getOrDefault("title_color", "2f80ed");
        String textColor = colors.getOrDefault("text_color", "434d58");
        String iconColor = colors.getOrDefault("icon_color", "1DB954");
        String bgColor = colors.getOrDefault("bg_color", "fffefe");
        String borderColor = colors.getOrDefault("border_color", "e4e2e2");
        String badgeColor = colors.getOrDefault("badge_color", "39d353");
        String dividerColor = colors.getOrDefault("divider_color", textColor);

        int dividerX = 340;
        int col1X = dividerX + 30;
        int col2X = dividerX + 250;
        int leftCenter = dividerX / 2;
        int imgSize = 110;
        int imgX = 25;
        int imgY = 50;
        int textX = imgX + imgSize + 15;
        int bottomY = 180;

        String coverImage = data.currentTrack().imageBase64().isEmpty()
                ? renderDefaultDisk(imgX + (imgSize / 2), imgY + (imgSize / 2), imgSize / 2)
                : String.format(
                        "<image x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" href=\"%s\" clip-path=\"url(#clip-main)\" class=\"album-art\"/>",
                        imgX, imgY, imgSize, imgSize, data.currentTrack().imageBase64());

        String statusText = data.currentTrack().isPlaying() ? "NOW PLAYING" : "LAST PLAYED";
        String equalizer = data.currentTrack().isPlaying() ? renderEqualizer(iconColor, textX + 10, 35) : "";

        // Badge de Plays
        String playsBadge = "";
        if (data.currentTrack().userPlayCount() > 0) {
            playsBadge = String.format(java.util.Locale.US,
                    """
                              <g transform="translate(%d, %d)">
                                  <rect x="-40" y="0" width="80" height="20" rx="10" fill="#%s" fill-opacity="0.15"/>
                                  <text x="0" y="14" text-anchor="middle" font-size="10" font-weight="bold" fill="#%s">%d plays</text>
                              </g>
                            """,
                    leftCenter, bottomY, badgeColor, badgeColor, data.currentTrack().userPlayCount());
        }

        String artistsList = renderList(data.topArtists(), col1X, 50, true, textColor, iconColor, false);
        String albumsList = renderList(data.topAlbums(), col2X, 50, false, textColor, iconColor, true);

        int rightCenter = dividerX + (800 - dividerX) / 2;
        String periodBadge = String.format(java.util.Locale.US, """
                    <g transform="translate(%d, %d)">
                        <rect x="-40" y="0" width="80" height="20" rx="10" fill="#%s" fill-opacity="0.15"/>
                        <text x="0" y="14" text-anchor="middle" font-size="10" font-weight="600" fill="#%s">%s</text>
                    </g>
                """, rightCenter, bottomY, badgeColor, badgeColor, periodText);

        String commonCss = getCommonStyles(colors);

        String trackName = capitalizeTitle(data.currentTrack().name());

        String content = String.format(java.util.Locale.US,
                """
                            <rect x="0.5" y="0.5" rx="10" height="214" width="799" fill="#%s" stroke="#%s" stroke-opacity="%s" />

                            <defs>
                                <clipPath id="clip-main"><rect x="%d" y="%d" width="%d" height="%d" rx="6" /></clipPath>
                                <clipPath id="clip-circle"><circle cx="16" cy="16" r="16" /></clipPath>
                                <clipPath id="clip-square"><rect x="0" y="0" width="32" height="32" rx="4" /></clipPath>
                            </defs>

                            <!-- ESQUERDA -->
                            <g class="fade-in d-1">
                                <text x="%d" y="30" text-anchor="middle" class="section-header">%s</text>
                                %s
                                <text x="%d" y="90" text-anchor="start" class="track-title">%s</text>
                                <text x="%d" y="115" text-anchor="start" class="track-artist">%s</text>
                                %s %s
                            </g>

                            <line x1="%d" y1="30" x2="%d" y2="%d" stroke="#%s" stroke-width="1" stroke-opacity="0.2" />

                            <!-- DIREITA -->
                            <g class="fade-in d-2">
                                <text x="%d" y="30" text-anchor="middle" class="section-header">Top Artists</text>
                                %s
                            </g>

                            <g class="fade-in d-3">
                                <text x="%d" y="30" text-anchor="middle" class="section-header">Top Albums</text>
                                %s
                            </g>

                            %s
                        """,
                bgColor, borderColor, hideBorder ? "0" : "1",
                imgX, imgY, imgSize, imgSize,
                leftCenter, statusText,
                coverImage,
                textX, escapeHtml(truncate(trackName, 16)),
                textX, escapeHtml(truncate(data.currentTrack().artist(), 25)),
                equalizer, playsBadge,
                dividerX, dividerX, bottomY, dividerColor,
                col1X + 90, artistsList,
                col2X + 90, albumsList,
                periodBadge);

        return String.format(java.util.Locale.US,
                """
                        <svg width="800" height="215" viewBox="0 0 800 215" fill="none" xmlns="http://www.w3.org/2000/svg">
                            <style>
                                %s
                                .section-header { font: 700 12px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; text-transform: uppercase; letter-spacing: 1px; }
                                .track-title { font: 700 19px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                                .track-artist { font: 400 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; opacity: 0.9; }
                                .stat-title { font: 600 13px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; }
                                .stat-sub { font: 400 11px 'Segoe UI', Ubuntu, Sans-Serif; fill: #%s; opacity: 0.7; }
                                .album-art { filter: drop-shadow(0px 8px 16px rgba(0,0,0,0.3)); }
                            </style>
                            %s
                        </svg>
                        """,
                commonCss, titleColor, titleColor, textColor, textColor, textColor,
                wrapWithLink(content, linkUrl));
    }

    // --- HELPERS ---
    private String describeArc(double x, double y, double radius, double startAngle, double endAngle) {
        // A single arc whose ends coincide is not rendered, so a full turn takes two halves.
        if (endAngle - startAngle >= 359.99) {
            return String.format(java.util.Locale.US,
                    "M %.2f %.2f A %.2f %.2f 0 1 1 %.2f %.2f A %.2f %.2f 0 1 1 %.2f %.2f",
                    x, y - radius, radius, radius, x, y + radius, radius, radius, x, y - radius);
        }

        double startRad = Math.toRadians(startAngle);
        double endRad = Math.toRadians(endAngle);

        startRad -= Math.PI / 2;
        endRad -= Math.PI / 2;

        double startX = x + Math.cos(startRad) * radius;
        double startY = y + Math.sin(startRad) * radius;
        double endX = x + Math.cos(endRad) * radius;
        double endY = y + Math.sin(endRad) * radius;

        int largeArc = (endAngle - startAngle) > 180 ? 1 : 0;

        return String.format(java.util.Locale.US, "M %.2f %.2f A %.2f %.2f 0 %d 1 %.2f %.2f",
                startX, startY, radius, radius, largeArc, endX, endY);
    }

    // =========================================================
    // WEEKLY FOCUS — aliases, ignorados e redistribuição
    // =========================================================

    private String aliasOf(String name) {
        return WeeklyFocus.aliasOf(name);
    }

    private List<com.n33miaz.stats.service.GithubService.LanguageStat> aggregateGhWithAliases(
            List<com.n33miaz.stats.service.GithubService.LanguageStat> raw, java.util.Set<String> ignored) {
        java.util.Map<String, long[]> sizes = new java.util.LinkedHashMap<>(); // {size, totalSizeAll}
        java.util.Map<String, String> colors = new java.util.HashMap<>();
        long grandTotal = 0;
        for (var s : raw) {
            String canonical = aliasOf(s.name());
            if (ignored.contains(canonical)) continue;
            sizes.computeIfAbsent(canonical, k -> new long[]{0})[0] += s.size();
            colors.putIfAbsent(canonical, s.color());
            grandTotal += s.size();
        }
        final long total = Math.max(grandTotal, 1);
        return sizes.entrySet().stream()
                .map(e -> new com.n33miaz.stats.service.GithubService.LanguageStat(
                        e.getKey(),
                        colors.getOrDefault(e.getKey(), "#858585"),
                        e.getValue()[0],
                        (e.getValue()[0] * 100.0) / total))
                .toList();
    }

    private String getLangColor(String lang) {
        if (lang == null)
            return "858585";

        java.util.Map<String, String> colors = new java.util.HashMap<>();
        colors.put("Java", "b07219");
        colors.put("TypeScript", "3178c6");
        colors.put("JavaScript", "f1e05a");
        colors.put("Python", "3572A5");
        colors.put("HTML", "e34c26");
        colors.put("CSS", "563d7c");
        colors.put("Vue", "41b883");
        colors.put("React", "61dafb");
        colors.put("C", "555555");
        colors.put("C++", "f34b7d");
        colors.put("C#", "178600");
        colors.put("Go", "00ADD8");
        colors.put("Rust", "dea584");
        colors.put("PHP", "4F5D95");
        colors.put("Ruby", "701516");
        colors.put("Kotlin", "A97BFF");
        colors.put("Swift", "F05138");
        colors.put("Dart", "00B4AB");
        colors.put("Shell", "89e051");
        // Groups of the grouped focus mode.
        colors.put("Scripts", "89e051");
        colors.put("Web", "ff8c00");
        colors.put("Docs", "d946ef");

        return colors.getOrDefault(lang, "858585");
    }

    /** Show every n-th x-axis label so that at most about 15 fit the chart width. */
    static int axisLabelStep(int points) {
        return Math.max(1, (int) Math.ceil(points / 15.0));
    }

    List<DailyStat> mergeData(
            com.n33miaz.stats.dto.GithubContributionResponse gh,
            com.n33miaz.stats.dto.WakaTimeSummaryResponse wk,
            int days,
            LocalDate end) {

        java.util.TreeMap<String, DailyStat> map = new java.util.TreeMap<>();
        java.time.format.DateTimeFormatter iso = java.time.format.DateTimeFormatter.ISO_DATE;
        LocalDate start = end.minusDays(days - 1);

        start.datesUntil(end.plusDays(1)).forEach(d -> {
            map.put(d.format(iso), new DailyStat(d.format(iso), 0, 0.0));
        });

        // dados do GitHub
        if (gh != null && gh.data() != null && gh.data().user() != null) {
            gh.data().user().contributionsCollection().contributionCalendar().weeks().forEach(week -> {
                week.contributionDays().forEach(day -> {
                    if (map.containsKey(day.date())) {
                        DailyStat current = map.get(day.date());
                        map.put(day.date(), new DailyStat(day.date(), day.contributionCount(), current.seconds));
                    }
                });
            });
        }

        // dados do WakaTime
        if (wk != null && wk.data() != null) {
            wk.data().forEach(summary -> {
                String date = summary.range().date();
                if (map.containsKey(date)) {
                    DailyStat current = map.get(date);
                    map.put(date, new DailyStat(date, current.commits, summary.grandTotal().totalSeconds()));
                }
            });
        }

        return new ArrayList<>(map.values());
    }

    private String formatDurationShort(long totalSeconds) {
        if (totalSeconds == 0)
            return "0m";
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0)
            return minutes == 0 ? hours + "h" : hours + "h " + minutes + "m";
        return minutes + "m";
    }

    private String formatDurationFull(long totalSeconds) {
        if (totalSeconds == 0)
            return "0m";
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        if (hours > 0) {
            return String.format("%dh %02dm", hours, minutes);
        }
        return minutes + "m";
    }

    record DailyStat(String date, int commits, double seconds) {
    }

    private String formatDateDDMM(String isoDate) {
        try {
            java.time.LocalDate date = java.time.LocalDate.parse(isoDate);
            return String.format("%02d/%02d", date.getDayOfMonth(), date.getMonthValue());
        } catch (Exception e) {
            return isoDate;
        }
    }

    private record Point(double x, double y) {
    }

    private String buildSmoothPath(List<Point> points, boolean closePath, int closeY, int closeXStart, int closeXEnd) {
        if (points.isEmpty())
            return "";

        StringBuilder path = new StringBuilder();
        path.append(String.format(java.util.Locale.US, "M %.2f %.2f", points.get(0).x, points.get(0).y));

        for (int i = 0; i < points.size() - 1; i++) {
            Point p0 = (i > 0) ? points.get(i - 1) : points.get(0);
            Point p1 = points.get(i);
            Point p2 = points.get(i + 1);
            Point p3 = (i < points.size() - 2) ? points.get(i + 2) : p2;

            double tension = 0.2;

            double cp1x = p1.x + (p2.x - p0.x) * tension;
            double cp1y = p1.y + (p2.y - p0.y) * tension;
            double cp2x = p2.x - (p3.x - p1.x) * tension;
            double cp2y = p2.y - (p3.y - p1.y) * tension;

            path.append(String.format(java.util.Locale.US,
                    " C %.2f %.2f, %.2f %.2f, %.2f %.2f",
                    cp1x, cp1y, cp2x, cp2y, p2.x, p2.y));
        }

        if (closePath) {
            path.append(String.format(java.util.Locale.US, " L %.2f %d L %d %d Z",
                    (double) closeXEnd, closeY, closeXStart, closeY));
        }

        return path.toString();
    }

    private String generateInteractivePoint(
            double x, double y,
            String pointColor, String strokeColor,
            String commitTextColor, String wakaTextColor,
            int commits, String time, String date,
            String anchor, boolean isMerged, double delaySeconds, double hitRadius) {

        StringBuilder tooltipContent = new StringBuilder();
        int currentY = 18;

        // Cabeçalho
        tooltipContent.append(String.format(java.util.Locale.US,
                "<text x='0' y='%d' text-anchor='middle' class='tooltip-header' font-weight='bold'>%s</text>", currentY,
                date));
        currentY += 20;
        if (commits >= 0) {
            tooltipContent.append(String.format(java.util.Locale.US,
                    "<text x='0' y='%d' text-anchor='middle' class='tooltip-text' fill='#%s'>Commits: %d</text>",
                    currentY, commitTextColor != null ? commitTextColor : "c9d1d9", commits));
            currentY += 16;
        }
        if (time != null) {
            tooltipContent.append(String.format(java.util.Locale.US,
                    "<text x='0' y='%d' text-anchor='middle' class='tooltip-text' fill='#%s'>Time: %s</text>", currentY,
                    wakaTextColor != null ? wakaTextColor : "c9d1d9", time));
            currentY += 16;
        }

        // Cálculos
        int boxWidth = 125;
        int boxHeight = currentY - 6;
        int boxY = -(boxHeight + 12);
        int xOffset = "start".equals(anchor) ? 45 : "end".equals(anchor) ? -45 : 0;
        if (y < boxHeight + 20)
            boxY = 20;

        return String.format(java.util.Locale.US,
                """
                        <g class="point-group" transform="translate(%.2f, %.2f)">
                            <circle cx="0" cy="0" r="%.2f" fill="transparent" />
                            <circle cx="0" cy="0" r="5" fill="#%s" stroke="#%s" stroke-width="2" class="visible-point point-anim" style="animation-delay: %.2fs" />
                            <g class="tooltip-container" transform="translate(%d, %d)">
                                <rect x="%d" y="0" width="%d" height="%d" class="tooltip-box" />
                                %s
                            </g>
                        </g>
                        """,
                x, y, hitRadius,
                pointColor, strokeColor, delaySeconds,
                xOffset, boxY, -boxWidth / 2, boxWidth, boxHeight, tooltipContent.toString());
    }

    private String capitalizeTitle(String text) {
        if (text == null || text.isEmpty())
            return "";
        return text.substring(0, 1).toUpperCase() + text.substring(1);
    }

    private String renderList(List<SimpleItem> items, int x, int yStart, boolean isCircle, String titleColor,
            String subColor, boolean showExtra) {
        if (items.isEmpty()) {
            return String.format("<text x=\"%d\" y=\"%d\" text-anchor=\"middle\" class=\"stat-sub\">No Data</text>",
                    x + 90, yStart + 60);
        }
        StringBuilder sb = new StringBuilder();
        int y = yStart;

        for (SimpleItem item : items) {
            String clipId = isCircle ? "clip-circle" : "clip-square";

            String imgContent;
            if (item.imageBase64() == null || item.imageBase64().isEmpty()) {
                if (isCircle) {
                    char initial = (item.title() == null || item.title().isEmpty()) ? '?' : item.title().charAt(0);
                    String color = String.format("%06x", (item.title().hashCode() & 0xFFFFFF));
                    imgContent = String.format(
                            """
                                    <circle cx='16' cy='16' r='16' fill='#%s' fill-opacity='0.5'/>
                                    <text x='16' y='21' text-anchor='middle' fill='#fff' font-weight='bold' font-size='14' font-family='Arial'>%s</text>
                                    """,
                            color, escapeHtml(String.valueOf(initial)));
                } else {
                    imgContent = String.format(
                            "<image width='32' height='32' href='%s' clip-path='url(#%s)' preserveAspectRatio='xMidYMid slice' />",
                            item.imageBase64(), clipId);
                }
            } else {
                imgContent = String.format("<image width='32' height='32' href='%s' clip-path='url(#%s)' />",
                        item.imageBase64(), clipId);
            }

            String subtitle = item.subtitle();
            if (showExtra && item.extraInfo() != null) {
                subtitle = item.extraInfo();
            }

            sb.append(String.format("""
                        <g transform="translate(%d, %d)">
                            %s
                            <text x="42" y="14" class="stat-title">%s</text>
                            <text x="42" y="28" class="stat-sub">%s</text>
                        </g>
                    """, x, y, imgContent,
                    escapeHtml(truncate(item.title(), 20)),
                    escapeHtml(truncate(subtitle, 25))));

            y += 42;
        }
        return sb.toString();
    }

    // --- Equalizador Animado ---
    private String renderEqualizer(String color, int x, int y) {
        return """
                    <g transform="translate(%d, %d)">
                        <rect width="3" height="10" fill="#%s"><animate attributeName="height" values="10;20;10" dur="0.8s" repeatCount="indefinite" /></rect>
                        <rect x="5" width="3" height="18" fill="#%s"><animate attributeName="height" values="18;8;18" dur="0.8s" repeatCount="indefinite" begin="0.1s" /></rect>
                        <rect x="10" width="3" height="12" fill="#%s"><animate attributeName="height" values="12;22;12" dur="0.8s" repeatCount="indefinite" begin="0.2s" /></rect>
                        <rect x="15" width="3" height="16" fill="#%s"><animate attributeName="height" values="16;6;16" dur="0.8s" repeatCount="indefinite" begin="0.3s" /></rect>
                    </g>
                """
                .formatted(x, y, color, color, color, color);
    }

    // --- Disco Padrão ---
    private String renderDefaultDisk(int cx, int cy, int r) {
        return String.format(
                "<circle cx='%d' cy='%d' r='%d' fill='#222' /><circle cx='%d' cy='%d' r='%d' fill='#111' />", cx, cy, r,
                cx, cy, r / 3);
    }

    // --- UTILS ---

    private static String colorAt(String[] overrides, int index, String fallback) {
        return index < overrides.length && !overrides[index].isEmpty() ? "#" + overrides[index] : fallback;
    }

    private String wrapWithLink(String content, String url) {
        if (url == null || url.isEmpty()) {
            return content;
        }
        return String.format("<a href=\"%s\" target=\"_blank\" style=\"cursor: pointer;\">%s</a>", escapeHtml(url), content);
    }

    private String escapeHtml(String s) {
        if (s == null)
            return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private String truncate(String text, int max) {
        if (text == null)
            return "";
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }

    private String kFormatter(int num) {
        if (num > 999) {
            return String.format("%.1fk", num / 1000.0);
        }
        return String.valueOf(num);
    }

    private List<String> wrapText(String text, int lineLimit, int maxLines) {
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

    private int estimateTextWidth(String text) {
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
}
