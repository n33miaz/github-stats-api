package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

class TypingServiceTest {

    private final TypingService service = new TypingService();

    private Document parse(String svg) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void defaultsToSingleHelloLine() throws Exception {
        Document d = parse(service.generateTyping(null, null, null, null));
        assertEquals(1, d.getElementsByTagName("animate").getLength());
        assertEquals("Hello", d.getElementsByTagName("text").item(0).getTextContent());
    }

    @Test
    void hasOneAnimatedElementPerLine() throws Exception {
        Document d = parse(service.generateTyping("one;two;three", "ff0000", 24, 600));
        assertEquals(3, d.getElementsByTagName("animate").getLength());
        assertEquals(3, d.getElementsByTagName("text").getLength());
    }

    @Test
    void escapesXmlInTextAndLabel() throws Exception {
        String svg = service.generateTyping("<script>alert(1)</script> & \"q\" 'a'", null, null, null);
        assertFalse(svg.contains("<script>"));
        assertTrue(svg.contains("&lt;script&gt;"));
        assertTrue(svg.contains("&amp;"));
        parse(svg);
    }

    @Test
    void invalidColorCannotInjectMarkup() throws Exception {
        String svg = service.generateTyping("a", "\"/><script>x</script>", null, null);
        assertFalse(svg.contains("<script"));
        assertTrue(svg.contains("#" + TypingService.DEFAULT_COLOR));
        parse(svg);
    }

    @Test
    void capsNumberOfLines() throws Exception {
        String raw = String.join(";", java.util.Collections.nCopies(25, "x"));
        assertEquals(TypingService.MAX_LINES, service.parseLines(raw).size());
        Document d = parse(service.generateTyping(raw, null, null, null));
        assertEquals(TypingService.MAX_LINES, d.getElementsByTagName("animate").getLength());
    }

    @Test
    void capsLineLength() {
        List<String> lines = service.parseLines("a".repeat(500));
        assertEquals(TypingService.MAX_LINE_LENGTH, lines.get(0).length());
    }

    @Test
    void dropsEmptyAndInvalidXmlCharacters() throws Exception {
        assertEquals(List.of("a", "b"), service.parseLines(" a ;; ;b\u0000"));
        parse(service.generateTyping("x\u0001y", null, null, null));
    }

    private double maxRevealWidth(String lines, Integer size, Integer width) throws Exception {
        Document d = parse(service.generateTyping(lines, null, size, width));
        String values = ((org.w3c.dom.Element) d.getElementsByTagName("animate").item(0)).getAttribute("values");
        return Double.parseDouble(values.split(";")[2]);
    }

    @Test
    void fullWidthGlyphsGetRevealWidthCoveringTwoEm() throws Exception {
        double w = maxRevealWidth("世界", 20, null);
        assertTrue(w >= 2 * 20 + 2, "reveal width " + w + " clips full-width glyphs");
        assertTrue(w <= TypingService.DEFAULT_WIDTH);
    }

    @Test
    void fullWidthRevealWidthStaysWithinCanvas() throws Exception {
        assertEquals(TypingService.MIN_WIDTH, maxRevealWidth("世".repeat(50), 20, 100), 0.001);
    }

    @Test
    void latinRevealWidthKeepsCurrentValue() throws Exception {
        assertEquals(5 * 20 * 0.6 + 2, maxRevealWidth("Hello", 20, null), 0.001);
    }

    @Test
    void clampsSizeAndWidth() throws Exception {
        Document d = parse(service.generateTyping("a", null, 9999, 99999));
        assertEquals("1200", d.getDocumentElement().getAttribute("width"));
        assertEquals(String.valueOf(TypingService.MAX_SIZE * 2), d.getDocumentElement().getAttribute("height"));
    }
}
