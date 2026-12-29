package com.n33miaz.stats.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.n33miaz.stats.dto.GithubContributionResponse;
import com.n33miaz.stats.dto.GithubResponse;
import com.n33miaz.stats.dto.StreakStatsDto;
import com.n33miaz.stats.dto.WakaTimeStatsResponse;
import com.n33miaz.stats.dto.WakaTimeSummaryResponse;

/** Made-up input for each card, reaching every branch that draws a colour. */
enum SampleCard {
    TEST, LOADING, PIN, PIN_NO_LANGUAGE, BANNER, BANNER_MONOGRAM, STATS, STREAK, LANGS, GRAPH, MUSIC, BADGE, BADGES, CONTRIB;

    static final Clock CLOCK = Clock.fixed(Instant.parse("2025-03-10T12:00:00Z"), ZoneOffset.UTC);

    String render(SvgService s, Map<String, String> colors) {
        return switch (this) {
            case TEST -> s.generateTestSvg("Sample");
            case LOADING -> s.generateLoadingCard("Loading...", 450, 220, colors, false);
            case PIN -> s.generateRepoCard(new GithubResponse.Repository("sample", "A sample repository", 12, 3,
                    new GithubResponse.PrimaryLanguage("Java", "#b07219"), null),
                    colors, false, true, null, null, 400, 800);
            case PIN_NO_LANGUAGE -> s.generateRepoCard(
                    new GithubResponse.Repository("sample", null, 0, 0, null, null),
                    colors, false, false, null, null, 400, 800);
            case BANNER -> s.generateProjectBanner("Title", "Subtitle", "Tag", colors,
                    "https://example.com/project", SvgService.BANNER_ICON_BOOK);
            case BANNER_MONOGRAM -> s.generateProjectBanner("Title", "Subtitle", "Tag", colors,
                    "https://example.com/project", SvgService.BANNER_ICON_MONOGRAM);
            case STATS -> s.generateStatsCard(
                    new GithubService.StatsData(1500, 40, 7, 5, 3000, new GithubService.Rank("A+", 80)),
                    colors, false, "120 hrs");
            case STREAK -> s.generateStreakCard(new StreakStatsDto(321, 4, "Mar 7 - Mar 10", 12, "Jan 1 - Jan 12"),
                    colors, false, "2 hrs 5 mins");
            case LANGS -> s.generateLanguageCard(
                    List.of(new GithubService.LanguageStat("Java", "#b07219", 700, 70),
                            new GithubService.LanguageStat("Go", "#00ADD8", 300, 30)),
                    new WakaTimeStatsResponse.Data(List.of(new WakaTimeStatsResponse.Item("Java", 60, "6 hrs"),
                            new WakaTimeStatsResponse.Item("Elixir", 40, "4 hrs")), List.of(), null),
                    colors, false, "https://example.com/w", WeeklyFocus.Mode.TIME,
                    java.util.Set.of());
            case GRAPH -> s.generateContributionGraph(contributions(), codingTime(), colors, false, "sample-user", 7);
            case MUSIC -> s.generateMusicDashboard(new LastFmService.MusicDashboardData(
                    new LastFmService.TrackInfo("song", "Sample Artist", "Album", "", true, "", 5),
                    List.of(new LastFmService.SimpleItem("Artist", "3 plays", "")),
                    List.of(new LastFmService.SimpleItem("Record", "Artist", "data:image/png;base64,AAAA"))),
                    colors, false, "7 Days", "https://example.com/m");
            case BADGE -> s.generateStandaloneBadge("Java", "data:image/png;base64,AAAA", colors, null);
            case BADGES -> s.generateBadgesGrid(List.of(new SvgService.BadgeItem("Java", ""),
                    new SvgService.BadgeItem("Go", "data:image/png;base64,AAAA")), 800, 10, colors, false);
            case CONTRIB -> new ContribService().render(contributions(), null, java.time.LocalDate.now(CLOCK),
                    new ContribService.Options(ContribService.Animation.SNAKE, ContribService.Metric.CONTRIBUTIONS,
                            11, 3, 20, ContribService.DARK_LEVELS, "0d1117", "8b949e", "30363d", "f78166", false,
                            false, 4, 7));
        };
    }

    /** The last day has equal heights for both series, which merges the two points. */
    private static GithubContributionResponse contributions() {
        return new GithubContributionResponse(new GithubContributionResponse.Data(
                new GithubContributionResponse.User(new GithubContributionResponse.ContributionsCollection(
                        new GithubContributionResponse.ContributionCalendar(List.of(
                                new GithubContributionResponse.Week(List.of(
                                        new GithubContributionResponse.ContributionDay("2025-03-08", 1, "x"),
                                        new GithubContributionResponse.ContributionDay("2025-03-10", 10, "x")))))))));
    }

    private static WakaTimeSummaryResponse codingTime() {
        return new WakaTimeSummaryResponse(List.of(day("2025-03-08", 14400), day("2025-03-10", 7200)));
    }

    private static WakaTimeSummaryResponse.Summary day(String date, double seconds) {
        return new WakaTimeSummaryResponse.Summary(new WakaTimeSummaryResponse.GrandTotal(seconds, ""),
                new WakaTimeSummaryResponse.Range(date));
    }
}
