package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.service.SvgService.SvgMergeItem;

class SvgServiceCompositionTest {

    private static final String MARKUP = "<script>x</script>";

    private final SvgService svgService = new SvgService(Clock.systemUTC());

    private List<SvgMergeItem> bannerAndPlaceholder() {
        return List.of(
                new SvgMergeItem(svgService.generateProjectBanner("T", "S", "G", Map.of(), null), "https://a.test"),
                new SvgMergeItem(svgService.generateLoadingCard("Repo not found", 300, 150, Map.of(), false), null));
    }

    private static void assertOwnViewports(String row) {
        assertTrue(row.contains("<svg x=\"0\" y=\"0\" width=\"800\" height=\"280\" viewBox=\"0 0 800 280\">"), row);
        assertTrue(row.contains("<svg x=\"815\" y=\"0\" width=\"300\" height=\"150\" viewBox=\"0 0 300 150\">"), row);
    }

    @Test
    void rowThatFitsKeepsEachCardViewport() {
        String row = svgService.mergeSvgsRowScaled(bannerAndPlaceholder(), 15, 4000);

        assertTrue(row.startsWith("<svg width=\"1115\" height=\"280\" viewBox=\"0 0 1115 280\""), row);
        assertOwnViewports(row);
    }

    @Test
    void scaledRowKeepsEachCardViewport() {
        String row = svgService.mergeSvgsRowScaled(bannerAndPlaceholder(), 15, 800);

        assertTrue(row.startsWith("<svg width=\"800\" height=\"201\" viewBox=\"0 0 1115 280\""), row);
        assertOwnViewports(row);
    }

    @Test
    void codingTimeIsEscapedOnTheStatsCard() {
        String card = svgService.generateStatsCard(
                new GithubService.StatsData(1, 1, 1, 1, 1, new GithubService.Rank("A", 50)), Map.of(), false, MARKUP);

        assertFalse(card.contains("<script>"), card);
    }

    @Test
    void externalLanguageDataIsEscaped() {
        String card = svgService.generateLanguageCard(
                List.of(new GithubService.LanguageStat("<b>", "\"><script>", 10, 100)),
                new WakaTimeStatsResponse.Data(
                        List.of(new WakaTimeStatsResponse.Item("<i>", 100, MARKUP)), List.of(), null),
                Map.of(), false, null, WeeklyFocus.Mode.TIME, java.util.Set.of());

        assertFalse(card.contains("<script>") || card.contains("<b>") || card.contains("<i>"), card);
    }

    @Test
    void repositoryLanguageIsEscapedOnThePin() {
        String card = svgService.generateRepoCard(
                new com.n33miaz.stats.dto.GithubResponse.Repository("n", "d", 1, 1,
                        new com.n33miaz.stats.dto.GithubResponse.PrimaryLanguage(MARKUP, "\"><script>"), null),
                Map.of(), false, true, null, null, 300, 400);

        assertFalse(card.contains("<script>"), card);
    }

    @Test
    void artistInitialIsEscapedOnTheMusicCard() {
        String card = svgService.generateMusicDashboard(
                new LastFmService.MusicDashboardData(
                        new LastFmService.TrackInfo("t", "a", "b", "", false, "", 0),
                        List.of(new LastFmService.SimpleItem("<artist", "1 play", "", null)), List.of()),
                Map.of(), false, "7 Days", null);

        assertTrue(card.contains(">&lt;</text>"), card);
    }
}
