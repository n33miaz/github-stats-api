package com.n33miaz.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.InputSource;

import com.n33miaz.stats.dto.GithubResponse.PrimaryLanguage;
import com.n33miaz.stats.dto.GithubResponse.Repository;

class RepoCardServiceTest {

    private static final Path SNAPSHOT = Path.of("src/test/resources/snapshots/cards/repo-default.svg");

    private final RepoCardService service = new RepoCardService();

    private static RepoCardService.Options options(RepoCardService.Animation animation) {
        return new RepoCardService.Options(animation, 3, "0d1117", "58a6ff", "8b949e", "2ea043", "30363d", true);
    }

    private static final RepoCardService.Options DRAW = options(RepoCardService.Animation.DRAW);
    private static final RepoCardService.Options NONE = options(RepoCardService.Animation.NONE);

    private static Repository repository(String name, String description, int stars, int forks,
            PrimaryLanguage language) {
        return new Repository(name, description, stars, forks, language, null);
    }

    private static Repository sample() {
        return repository("sample-project", "A small service that turns repository data into animated cards, "
                + "ready to be used in any project page.", 1284, 97, new PrimaryLanguage("Java", "#b07219"));
    }

    private static void assertValidXml(String svg) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(svg)));
    }

    private static String line(String svg) {
        Matcher m = Pattern.compile("<path class=\"l\"[^>]* d=\"([^\"]+)\"").matcher(svg);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void sampleRepositoryMatchesTheSnapshot() throws Exception {
        String svg = service.render(sample(), DRAW);

        assertValidXml(svg);
        assertThat(svg).contains(">sample-project<", ">1.3k<", ">97<", ">Java<", "fill=\"#b07219\"",
                "aria-label=\"sample-project: 1284 stars, 97 forks\"");
        assertThat(svg.getBytes(StandardCharsets.UTF_8).length).isLessThan(RepoCardService.MAX_BYTES);
        if (Boolean.getBoolean("snapshots.update")) {
            Files.writeString(SNAPSHOT, svg);
        }
        assertThat(svg).isEqualTo(Files.readString(SNAPSHOT));
    }

    @Test
    void theLineIsDrawnBehindTheTextAndStandsStillForReducedMotion() {
        String svg = service.render(sample(), DRAW);

        assertThat(svg).contains("animation:draw 3.00s", "@keyframes draw",
                "@media (prefers-reduced-motion:reduce){.l{animation:none;stroke-dasharray:none}}")
                .doesNotContain("<script", "<animate", "href");
        assertThat(svg.lastIndexOf("class=\"l\"")).isPositive().isLessThan(svg.indexOf("<text"));
    }

    @Test
    void noAnimationDrawsTheSameLineComplete() throws Exception {
        String still = service.render(sample(), NONE);

        assertValidXml(still);
        assertThat(still).doesNotContain("animation", "@keyframes", "dasharray", "dashoffset");
        assertThat(line(still)).isEqualTo(line(service.render(sample(), DRAW)));
    }

    @Test
    void eachRepositoryKeepsItsOwnLine() {
        String first = line(service.render(repository("one", null, 0, 0, null), DRAW));

        assertThat(line(service.render(repository("one", "changed", 5, 5, null), DRAW))).isEqualTo(first);
        assertThat(line(service.render(repository("two", null, 0, 0, null), DRAW))).isNotEqualTo(first);
    }

    @Test
    void emptyDataGivesACompleteCard() throws Exception {
        for (Repository empty : new Repository[] { repository("bare", null, 0, 0, null),
                repository("bare", " \n ", 0, 0, new PrimaryLanguage(null, null)) }) {
            String svg = service.render(empty, DRAW);

            assertValidXml(svg);
            assertThat(svg).contains(">bare<", ">0<").doesNotContain("null", "<circle", "class=\"d\"");
        }
        String unnamed = service.render(repository(null, null, 0, 0, null), DRAW);
        assertValidXml(unnamed);
        assertThat(unnamed).doesNotContain("null");
    }

    @Test
    void singleStarAndForkUseSingularWords() {
        assertThat(service.render(repository("solo", null, 1, 1, null), DRAW)).contains("solo: 1 star, 1 fork\"");
    }

    @Test
    void veryLargeCountsStayShort() throws Exception {
        String svg = service.render(repository("big", null, Integer.MAX_VALUE, 999_950, null), DRAW);

        assertValidXml(svg);
        assertThat(svg).contains(">2.1B<", ">1M<");
    }

    @Test
    void longTextsAreShortened() throws Exception {
        String svg = service.render(repository("n".repeat(100), "word ".repeat(200), 1, 1,
                new PrimaryLanguage("L".repeat(500), "#123456")), DRAW);

        assertValidXml(svg);
        assertThat(svg).contains("n...<", "L...<").doesNotContain("L".repeat(40))
                .containsPattern("class=\"d\">(?:word )+[word]*\\.\\.\\.<");
        assertThat(Pattern.compile("class=\"d\"").matcher(svg).results().count()).isEqualTo(2);
        assertThat(service.render(repository("x", "y".repeat(5000), 1, 1, null), DRAW)).contains("y...<");
    }

    @Test
    void descriptionsWrapBetweenWords() {
        String svg = service.render(sample(), DRAW);

        assertThat(Pattern.compile("class=\"d\">([^<]+)<").matcher(svg).results().map(r -> r.group(1)).toList())
                .hasSize(2).allSatisfy(text -> assertThat(text).isEqualTo(text.strip()))
                .satisfies(lines -> assertThat(String.join(" ", lines)).isEqualTo(sample().description()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "</text><script>alert(1)</script>", "\" onload=\"x", "a & b %s %d", "\uD83D\u0000\uFFFF",
            "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80"
                    + "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80"
                    + "\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80\uD83D\uDE80" })
    void hostileTextStaysText(String text) throws Exception {
        String svg = service.render(repository(text, text, 1, 1, new PrimaryLanguage(text, text)), DRAW);

        assertValidXml(svg);
        assertThat(svg).doesNotContain("<script", "\" onload", "fill=\"" + text);
    }

    @Test
    void anInvalidLanguageColourFallsBackToTheLineColour() {
        for (String color : new String[] { null, "", "red", "#12", "#12345g", "\"/><script>" }) {
            assertThat(service.render(repository("x", null, 1, 1, new PrimaryLanguage("Java", color)), DRAW))
                    .as(color).contains("<circle cx=\"30\" cy=\"121\" r=\"5\" fill=\"#2ea043\"");
        }
    }

    @Test
    void noticesAreStill() throws Exception {
        String svg = service.renderNotice("<b>&", DRAW);

        assertValidXml(svg);
        assertThat(svg).contains(">&lt;b&gt;&amp;<").doesNotContain("animation", "class=\"l\"");
    }
}
