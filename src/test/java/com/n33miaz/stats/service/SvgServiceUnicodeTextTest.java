package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.dto.GithubResponse;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/** Profile text comes from third parties, so no value may break the whole image. */
class SvgServiceUnicodeTextTest {

    private static final String EMOJI = "\uD83D\uDE00";

    private final SvgService svgService = new SvgService(SampleCard.CLOCK);

    private static String textOf(String svg) throws Exception {
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(svg)));
        return document.getDocumentElement().getTextContent();
    }

    @Test
    void repoCardStaysValidWithControlCharactersInDescription() throws Exception {
        String svg = svgService.generateRepoCard(
                new GithubResponse.Repository("sample", "bell\u0007 and\uFFFF text", 1, 1,
                        new GithubResponse.PrimaryLanguage("Ja\u0001va", "#b07219"), null),
                Map.of(), false, true, null, null, 400, 800);

        String text = textOf(svg);
        assertTrue(text.contains("bell and text"), text);
        assertTrue(text.contains("Java"), text);
    }

    @Test
    void musicCardStaysValidWhenTheTitleIsCutInsideAnEmoji() throws Exception {
        String title = "a".repeat(15) + EMOJI + " tail";
        String svg = svgService.generateMusicDashboard(new LastFmService.MusicDashboardData(
                new LastFmService.TrackInfo(title, "Artist", "Album", "", true, "", 5), List.of(), List.of()),
                Map.of(), false, "7 Days", "https://example.com/m");

        String text = textOf(svg);
        assertTrue(text.contains("A" + "a".repeat(14) + "..."), text);
    }
}
