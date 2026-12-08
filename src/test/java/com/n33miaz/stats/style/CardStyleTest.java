package com.n33miaz.stats.style;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.controller.BorderPolicy;
import com.n33miaz.stats.service.SvgService;
import java.time.Clock;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

class CardStyleTest {

    private static final String CARD = "<svg width=\"400\" height=\"200\" viewBox=\"0 0 400 200\" fill=\"none\">"
            + "<rect x=\"0.5\" y=\"0.5\" rx=\"10\" height=\"199\" width=\"399\" fill=\"#0d1117\" stroke=\"#e4e2e2\" stroke-opacity=\"0\" />"
            + "<text x=\"0\" y=\"15\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"600\" fill=\"#39d353\">2,159 hrs</text>"
            + "</svg>";

    @Test
    void classicLeavesTheCardUntouched() {
        assertEquals(CARD, CardStyle.apply(CARD, CardStyle.Variant.CLASSIC, null));
    }

    @Test
    void timeBadgeGetsANamedSansFontInsteadOfTheSerifDefault() {
        String out = CardStyle.apply(CARD, CardStyle.Variant.SOFT, null);
        assertTrue(out.contains("class=\"cs-time\""));
        assertFalse(out.contains("font-size=\"11\" font-weight=\"600\" fill=\"#39d353\""));
        assertTrue(out.contains(".cs-time{font:600 11.5px 'Segoe UI Variable Text'"));
        assertTrue(out.contains("sans-serif"));
    }

    @Test
    void badgeFontParameterOverridesTheVariantFont() {
        String out = CardStyle.apply(CARD, CardStyle.Variant.SOFT, CardStyle.BadgeFont.MONO);
        assertTrue(out.contains("ui-monospace"));
    }

    @Test
    void softRoundsCornersAndAddsTextureOverlay() {
        String out = CardStyle.apply(CARD, CardStyle.Variant.SOFT, null);
        assertTrue(out.contains("rx=\"14\" height=\"199\" width=\"399\" fill=\"#0d1117\""));
        assertTrue(out.contains("fill=\"url(#cs-tex)\""));
        assertTrue(out.contains("<linearGradient id=\"cs-tex\""));
        assertTrue(out.contains("text-rendering=\"geometricPrecision\""));
    }

    @Test
    void textureOverlayStaysInsideTheStroke() {
        String out = CardStyle.apply(CARD, CardStyle.Variant.SOFT, null);
        assertTrue(out.contains("<rect x=\"1\" y=\"1\" rx=\"13.5\" height=\"198\" width=\"398\" fill=\"url(#cs-tex)\""));
    }

    @Test
    void contributionGridSurfaceIsStyledAndItsCellsAreNot() {
        String grid = "<svg width=\"800\" height=\"140\"><rect x=\".5\" y=\".5\" width=\"799\" height=\"139\" rx=\"6\" "
                + "fill=\"#0d1117\" stroke=\"#30363d\" stroke-opacity=\"0\"/><rect x=\"0\" y=\"0\" width=\"11\" "
                + "height=\"11\" rx=\"2\" fill=\"#39d353\"/></svg>";

        String out = CardStyle.apply(grid, CardStyle.Variant.GLASS, null);

        assertTrue(out.contains("width=\"799\" height=\"139\" rx=\"16\" fill=\"#0d1117\""));
        assertTrue(out.contains("<rect x=\"1\" y=\"1\" rx=\"15.5\" height=\"138\" width=\"798\" fill=\"url(#cs-tex)\""));
        assertTrue(out.contains("height=\"11\" rx=\"2\" fill=\"#39d353\""));
    }

    @Test
    void svgWithoutACardSurfaceOrTimeBadgeIsReturnedUnchanged() {
        String plain = "<svg>card</svg>";
        assertEquals(plain, CardStyle.apply(plain, CardStyle.Variant.SOFT, null));
        String loading = "<svg width=\"400\" height=\"60\"><text>Loading</text></svg>";
        assertEquals(loading, CardStyle.apply(loading, CardStyle.Variant.GLASS, CardStyle.BadgeFont.MONO));
    }

    @Test
    void everyCardOfATwoCardLayoutGetsTheSurfaceAndOneSharedDefinition() {
        String card = "<rect x=\"0.5\" y=\"0.5\" rx=\"10\" height=\"199\" width=\"399\" fill=\"#0d1117\" />";
        String layout = "<svg width=\"810\" height=\"200\"><svg x=\"0\">" + card + "</svg><svg x=\"410\">" + card + "</svg></svg>";
        String out = CardStyle.apply(layout, CardStyle.Variant.SOFT, null);
        assertEquals(2, out.split("class=\"cs-tex\"", -1).length - 1);
        assertEquals(1, out.split("id=\"cs-tex\"", -1).length - 1);
        assertFalse(out.contains("rx=\"10\""));
    }

    @Test
    void badgeRowsGetTheVariantRadiusAndCrispIcons() {
        String row = "<svg width=\"800\" height=\"41\" fill=\"none\"><rect x=\"76\" y=\"1\" width=\"121\" height=\"35\" rx=\"6\""
                + " fill=\"#0d1117\" stroke=\"#30363d\" stroke-width=\"1\" stroke-opacity=\"0.6\" /></svg>";
        String out = CardStyle.apply(row, CardStyle.Variant.SOFT, null);
        assertTrue(out.contains("height=\"35\" rx=\"8\""));
        assertTrue(out.contains("image{image-rendering:optimizeQuality}"));
        assertEquals(row, CardStyle.apply(row, CardStyle.Variant.CLASSIC, null));
    }

    @Test
    void styledRootKeepsItsOriginalLeadingAttributes() {
        String out = CardStyle.apply(CARD, CardStyle.Variant.SOFT, null);
        assertTrue(out.startsWith("<svg width=\"400\""));
        assertTrue(out.contains("fill=\"none\" text-rendering=\"geometricPrecision\"><style>"));
    }

    @Test
    void eachVariantHasItsOwnRadius() {
        assertTrue(CardStyle.apply(CARD, CardStyle.Variant.GLASS, null).contains("rx=\"16\" height=\"199\""));
        assertTrue(CardStyle.apply(CARD, CardStyle.Variant.CRISP, null).contains("rx=\"8\" height=\"199\""));
    }

    @Test
    void unknownNamesFallBack() {
        assertEquals(CardStyle.Variant.SOFT, CardStyle.Variant.parse("nope", CardStyle.Variant.SOFT));
        assertEquals(CardStyle.Variant.GLASS, CardStyle.Variant.parse(" Glass ", CardStyle.Variant.SOFT));
        assertEquals(null, CardStyle.BadgeFont.parse("", null));
    }

    @Test
    void borderIsOffByDefaultAndFollowsTheParameters() {
        BorderPolicy policy = new BorderPolicy(false);
        assertTrue(policy.hide(null, null, null));
        assertFalse(policy.hide(true, null, null));
        assertFalse(policy.hide(null, null, "ff0000"));
        assertTrue(policy.hide(false, null, "ff0000"));
        assertTrue(policy.hide(null, true, "ff0000"));
        assertFalse(policy.hide(true, true, null));
        assertFalse(new BorderPolicy(true).hide(null, null, null));
    }

    @Test
    void bannerFrameUsesTheChosenColour() {
        SvgService svg = new SvgService(Clock.systemUTC());
        String banner = svg.generateProjectBanner("T", "S", "G", new HashMap<>(), null);
        String framed = svg.withFrame(banner, "ff00aa", 12);
        assertTrue(framed.contains("stroke=\"#ff00aa\""));
        assertTrue(framed.contains("width=\"799\" height=\"279\""));
    }

    @Test
    void badgeOutlineDisappearsWhenTheBorderIsOff() {
        SvgService svg = new SvgService(Clock.systemUTC());
        assertTrue(svg.generateStandaloneBadge("Java", "", new HashMap<>(), null, true).contains("stroke-opacity=\"0\""));
        assertTrue(svg.generateStandaloneBadge("Java", "", new HashMap<>(), null, false).contains("stroke-opacity=\"0.6\""));
    }
}
