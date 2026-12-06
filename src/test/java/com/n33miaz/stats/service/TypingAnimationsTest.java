package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.n33miaz.stats.service.TypingService.Options;

class TypingAnimationsTest {

    private final TypingService service = new TypingService();

    private static Options with(String key, String value) {
        return new Options(null, null, null, key.equals("theme") ? value : null,
                key.equals("animation") ? value : null, key.equals("cursor") ? value : null,
                key.equals("cursor_color") ? value : null, key.equals("center") ? value : null,
                key.equals("v_center") ? value : null, key.equals("height") ? value : null,
                key.equals("pause") ? value : null, key.equals("speed") ? value : null,
                key.equals("repeat") ? value : null, key.equals("font") ? value : null,
                key.equals("weight") ? value : null);
    }

    private static Document parse(String svg) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    }

    private Document render(String lines, Options o) throws Exception {
        return parse(service.generateTyping(lines, o));
    }

    private static String golden(String name) throws Exception {
        return Files.readString(Path.of("src/test/resources/typing", name)).replace("\r\n", "\n");
    }

    private static int count(Document d, String tag) {
        return d.getElementsByTagName(tag).getLength();
    }

    private static Element animateOf(Document d, String attr) {
        var all = d.getElementsByTagName("animate");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            if (attr.equals(e.getAttribute("attributeName"))) {
                return e;
            }
        }
        return null;
    }

    @Test
    void defaultOutputIsUnchanged() throws Exception {
        assertEquals(golden("default.svg"), service.generateTyping(null, null, null, null).replace("\r\n", "\n"));
        assertEquals(golden("three-lines.svg"),
                service.generateTyping("one;two;three", "ff0000", 24, 600).replace("\r\n", "\n"));
        assertEquals(service.generateTyping("a;b", null, null, null),
                service.generateTyping("a;b", Options.basic(null, null, null)));
    }

    @Test
    void unknownAnimationFallsBackToType() {
        assertEquals(service.generateTyping("a", null, null, null),
                service.generateTyping("a", with("animation", "<script>")));
    }

    @Test
    void typeAnimatesClipWidthOnly() throws Exception {
        Document d = render("a;b", with("animation", "type"));
        assertEquals(2, count(d, "clipPath"));
        assertEquals(2, count(d, "animate"));
        assertEquals(0, count(d, "animateTransform"));
    }

    @Test
    void fadeAnimatesOpacityWithoutClip() throws Exception {
        Document d = render("a;b", with("animation", "fade"));
        assertEquals(0, count(d, "clipPath"));
        assertEquals(2, count(d, "g"));
        Element a = animateOf(d, "opacity");
        assertNotNull(a);
        assertEquals("0;0;1;1;0;0", a.getAttribute("values"));
        assertEquals("indefinite", a.getAttribute("repeatCount"));
    }

    @Test
    void slideAnimatesTranslateUp() throws Exception {
        Document d = render("a;b;c", with("animation", "slide"));
        assertEquals(0, count(d, "clipPath"));
        assertEquals(3, count(d, "animateTransform"));
        Element t = (Element) d.getElementsByTagName("animateTransform").item(0);
        assertEquals("translate", t.getAttribute("type"));
        String[] v = t.getAttribute("values").split(";");
        assertEquals("0 0", v[2]);
        assertTrue(v[0].startsWith("0 ") && !v[0].startsWith("0 -"));
        assertTrue(v[4].startsWith("0 -"));
    }

    @Test
    void eraseLeftMovesLeftEdgeWhileShrinking() throws Exception {
        Document d = render("Hello", with("animation", "erase-left"));
        Element w = animateOf(d, "width");
        Element x = animateOf(d, "x");
        assertNotNull(x);
        assertEquals(w.getAttribute("keyTimes"), x.getAttribute("keyTimes"));
        String[] wv = w.getAttribute("values").split(";");
        String[] xv = x.getAttribute("values").split(";");
        assertEquals("0", wv[4]);
        assertEquals(wv[2], xv[4]);
        assertEquals("0", xv[0]);
    }

    @Test
    void blinkTypesOnceAndKeepsBlinkingCursor() throws Exception {
        Document d = render("Hello", with("animation", "blink"));
        Element w = animateOf(d, "width");
        assertEquals("1", w.getAttribute("repeatCount"));
        assertEquals("freeze", w.getAttribute("fill"));
        String[] wv = w.getAttribute("values").split(";");
        assertEquals(wv[2], wv[5]);
        assertEquals(1, count(d, "rect") - count(d, "clipPath"));
        Element blink = (Element) d.getElementsByTagName("rect").item(1);
        Element b = (Element) blink.getElementsByTagName("animate").item(1);
        assertEquals("opacity", b.getAttribute("attributeName"));
        assertEquals("indefinite", b.getAttribute("repeatCount"));
    }

    @Test
    void blinkCanLoopWhenRepeatIsTrue() throws Exception {
        Document d = render("Hello", new Options(null, null, null, null, "blink", null, null, null, null, null, null,
                null, "true", null, null));
        assertEquals("indefinite", animateOf(d, "width").getAttribute("repeatCount"));
    }

    @Test
    void repeatFalseStopsOnLastLine() throws Exception {
        for (String anim : new String[] { "type", "fade", "slide", "erase-left" }) {
            String svg = service.generateTyping("a;b", new Options(null, null, null, null, anim, null, null, null,
                    null, null, null, null, "false", null, null));
            assertFalse(svg.contains("repeatCount=\"indefinite\""), anim);
            assertTrue(svg.contains("fill=\"freeze\""), anim);
            parse(svg);
        }
        Document d = render("a;b", with("repeat", "false"));
        String[] last = ((Element) d.getElementsByTagName("animate").item(1)).getAttribute("values").split(";");
        assertEquals(last[2], last[4]);
        assertEquals(last[2], last[5]);
        String[] first = ((Element) d.getElementsByTagName("animate").item(0)).getAttribute("values").split(";");
        assertEquals("0", first[5]);
    }

    @Test
    void cursorStylesAndColor() throws Exception {
        for (String style : new String[] { "bar", "underscore", "block" }) {
            for (String anim : new String[] { "type", "erase-left", "blink", "fade", "slide" }) {
                String svg = service.generateTyping("Hi", new Options(null, null, null, null, anim, style, "ff0000",
                        null, null, null, null, null, null, null, null));
                assertTrue(svg.contains("fill=\"#ff0000\""), style + anim);
                parse(svg);
            }
        }
        assertEquals(service.generateTyping("Hi", null, null, null), service.generateTyping("Hi", with("cursor", "none")));
        String blinkNone = service.generateTyping("Hi", new Options(null, null, null, null, "blink", "none", null,
                null, null, null, null, null, null, null, null));
        assertEquals(1, count(parse(blinkNone), "rect"));
    }

    @Test
    void cursorDefaultsToTextColor() {
        String svg = service.generateTyping("Hi", new Options("00ff00", null, null, null, null, "bar", null, null,
                null, null, null, null, null, null, null));
        assertEquals(2, svg.split("fill=\"#00ff00\"", -1).length - 1);
        assertFalse(svg.contains("fill=\"#2f80ed\""));
    }

    @Test
    void centeringKeepsTwoLongLinesInsideTheCanvas() throws Exception {
        String line = "a".repeat(40);
        for (String anim : new String[] { "type", "fade", "slide", "erase-left", "blink" }) {
            Document d = parse(service.generateTyping(line + ";" + line, new Options(null, 35, 1000, null, anim,
                    "block", null, "true", "true", null, null, null, null, null, null)));
            assertEquals("1000", d.getDocumentElement().getAttribute("width"));
            int h = Integer.parseInt(d.getDocumentElement().getAttribute("height"));
            var texts = d.getElementsByTagName("text");
            assertEquals(2, texts.getLength());
            Element t = (Element) texts.item(0);
            assertEquals("middle", t.getAttribute("text-anchor"), anim);
            assertEquals("500.00", t.getAttribute("x"), anim);
            int baseline = Integer.parseInt(t.getAttribute("y"));
            assertTrue(baseline - 35 * 0.8 >= 0 && baseline + 35 * 0.2 <= h, anim + " vertical fit");
            if (anim.equals("type") || anim.equals("erase-left") || anim.equals("blink")) {
                Element rect = (Element) d.getElementsByTagName("rect").item(0);
                double left = Double.parseDouble(rect.getAttribute("x"));
                String[] wv = animateOf(d, "width").getAttribute("values").split(";");
                double fw = Double.parseDouble(wv[2]);
                assertTrue(fw >= 40 * 35 * 0.6, "reveal covers text");
                assertEquals(1000 - fw, left * 2, 0.02);
                assertTrue(left >= 0 && left + fw <= 1000);
            }
        }
    }

    @Test
    void verticalCenterPlacesBaselineMidHeight() throws Exception {
        Document d = render("a", new Options(null, 20, null, null, null, null, null, null, "true", "100", null, null,
                null, null, null));
        Element t = (Element) d.getElementsByTagName("text").item(0);
        assertEquals("100", d.getDocumentElement().getAttribute("height"));
        assertEquals(57, Integer.parseInt(t.getAttribute("y")));
        assertEquals("1", t.getAttribute("x"));
        assertEquals("", t.getAttribute("text-anchor"));
    }

    @Test
    void clampsHeightSpeedPauseAndWeight() throws Exception {
        assertEquals("20", render("a", new Options(null, 8, null, null, null, null, null, null, null, "1", null, null, null,
                null, null)).getDocumentElement().getAttribute("height"));
        assertEquals("30", render("a", with("height", "1")).getDocumentElement().getAttribute("height"));
        assertEquals("200", render("a", with("height", "99999")).getDocumentElement().getAttribute("height"));
        // never shorter than the glyphs need
        assertEquals("96", render("a", new Options(null, 64, null, null, null, null, null, null, null, "20", null,
                null, null, null, null)).getDocumentElement().getAttribute("height"));
        assertEquals(service.generateTyping("a", with("speed", "4")), service.generateTyping("a", with("speed", "100")));
        assertEquals(service.generateTyping("a", with("speed", "0.25")),
                service.generateTyping("a", with("speed", "-3")));
        assertEquals(service.generateTyping("a", with("pause", "5")), service.generateTyping("a", with("pause", "50")));
        assertEquals(service.generateTyping("a", with("pause", "0.1")), service.generateTyping("a", with("pause", "0")));
        assertTrue(service.generateTyping("a", with("weight", "1")).contains("font-weight=\"400\""));
        assertTrue(service.generateTyping("a", with("weight", "5000")).contains("font-weight=\"900\""));
        assertTrue(service.generateTyping("a", with("weight", "650")).contains("font-weight=\"700\""));
        assertFalse(service.generateTyping("a", with("weight", "bold")).contains("font-weight"));
    }

    @Test
    void speedAndPauseChangeTheTimeline() {
        double base = duration(service.generateTyping("Hello", with("speed", "1")));
        assertTrue(duration(service.generateTyping("Hello", with("speed", "2"))) < base);
        assertTrue(duration(service.generateTyping("Hello", with("pause", "3"))) > base);
    }

    private static double duration(String svg) {
        var m = java.util.regex.Pattern.compile("dur=\"([0-9.]+)s\"").matcher(svg);
        assertTrue(m.find());
        return Double.parseDouble(m.group(1));
    }

    @Test
    void invalidValuesFallBackToDefaults() {
        String expected = service.generateTyping("a", null, null, null);
        for (String key : new String[] { "animation", "cursor", "cursor_color", "center", "v_center", "height",
                "pause", "speed", "repeat", "font", "weight", "theme" }) {
            assertEquals(expected, service.generateTyping("a", with(key, "\"><script>x</script>")), key);
            assertEquals(expected, service.generateTyping("a", with(key, "NaN")), key);
        }
    }

    @Test
    void fontIsLimitedToTheAllowList() throws Exception {
        String serif = service.generateTyping("a", with("font", "SERIF"));
        assertTrue(serif.contains("font-family=\"Georgia, 'Times New Roman', serif\""));
        String bad = service.generateTyping("a", with("font", "x\" onload=\"alert(1)"));
        assertTrue(bad.contains("'Courier New', Courier, monospace"));
        assertFalse(bad.contains("onload"));
        parse(serif);
    }

    @Test
    void themeSetsColorAndColorOverridesIt() {
        assertTrue(service.generateTyping("a", with("theme", "dracula")).contains("fill=\"#ff6e96\""));
        String both = service.generateTyping("a", new Options("00ff00", null, null, "dracula", null, null, null, null,
                null, null, null, null, null, null, null));
        assertTrue(both.contains("fill=\"#00ff00\""));
        assertFalse(both.contains("ff6e96"));
        assertEquals(service.generateTyping("a", null, null, null), service.generateTyping("a", with("theme", "n33miaz")));
    }

    @Test
    void escapingHoldsForEveryAnimation() throws Exception {
        for (String anim : new String[] { "type", "fade", "slide", "erase-left", "blink" }) {
            String svg = service.generateTyping("<b onload=x>&\"'", with("animation", anim));
            assertFalse(svg.contains("<b "), anim);
            assertTrue(svg.contains("&lt;b onload=x&gt;&amp;&quot;&apos;"), anim);
            parse(svg);
        }
    }

    private static Options opts(String animation, String cursor, String center, String font, Integer size,
            Integer width) {
        return new Options(null, size, width, null, animation, cursor, null, center, null, null, null, null, null,
                font, null);
    }

    private static double baseX(Document d) {
        Element r = (Element) d.getElementsByTagName("clipPath").item(0).getFirstChild();
        return Double.parseDouble(r.getAttribute("x"));
    }

    private static double sumAt(Document d, String attr, int index) {
        var all = d.getElementsByTagName("animate");
        double sum = 0;
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            if (attr.equals(e.getAttribute("attributeName"))
                    && e.getParentNode().getNodeName().equals("rect")
                    && e.getParentNode().getParentNode().getNodeName().equals("clipPath")) {
                sum += Double.parseDouble(e.getAttribute("values").split(";")[index]);
            }
        }
        return sum;
    }

    @Test
    void proportionalFontHoldRevealCoversTheCanvasWhenTheEstimateFallsShort() throws Exception {
        Document d = render("W".repeat(40), opts("type", null, null, "serif", 20, 1000));
        assertEquals(1000, baseX(d) + sumAt(d, "x", 2) + sumAt(d, "width", 2), 0.01);
        assertEquals(0, sumAt(d, "width", 4), 0.01);
    }

    @Test
    void proportionalFontHoldRevealCoversTheCanvasWhenCentered() throws Exception {
        Document d = render("W".repeat(40), opts("type", null, "true", "serif", 20, 1000));
        assertEquals(0, baseX(d) + sumAt(d, "x", 2), 0.01);
        assertEquals(1000, sumAt(d, "width", 2), 0.01);
    }

    @Test
    void typeCursorFollowsTheShrinkingRevealWhileDeleting() throws Exception {
        Document d = render("Hello;World", opts("type", "bar", null, null, null, null));
        var rects = d.getElementsByTagName("rect");
        Element cursorMove = null;
        for (int i = 0; i < rects.getLength(); i++) {
            Element r = (Element) rects.item(i);
            if (r.getParentNode().getNodeName().equals("g")) {
                cursorMove = (Element) r.getElementsByTagName("animate").item(0);
                break;
            }
        }
        assertNotNull(cursorMove);
        assertEquals("x", cursorMove.getAttribute("attributeName"));
        String[] v = cursorMove.getAttribute("values").split(";");
        assertEquals(v[0], v[4]);
        assertFalse(v[2].equals(v[4]));
    }

    @Test
    void typeCursorStaysAtTheEndOfTheKeptFinalLine() throws Exception {
        Document d = render("Hello", new Options(null, null, null, null, "type", "bar", null, null, null, null,
                null, null, "false", null, null));
        var rects = d.getElementsByTagName("rect");
        Element g = null;
        for (int i = 0; i < rects.getLength(); i++) {
            Element r = (Element) rects.item(i);
            if (r.getParentNode().getNodeName().equals("g")) {
                g = (Element) r.getElementsByTagName("animate").item(0);
                break;
            }
        }
        String[] v = g.getAttribute("values").split(";");
        assertEquals(v[2], v[4]);
        assertEquals(v[2], v[5]);
    }}
