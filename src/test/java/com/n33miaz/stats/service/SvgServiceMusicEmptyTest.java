package com.n33miaz.stats.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import com.n33miaz.stats.service.LastFmService.SimpleItem;
import com.n33miaz.stats.service.LastFmService.TrackInfo;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class SvgServiceMusicEmptyTest {

    private final SvgService svgService =
            new SvgService(Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC));

    private static final TrackInfo NO_TRACK = new TrackInfo("No Track", "Unknown", "", "", false, "—", 0);

    private String card(List<SimpleItem> artists, List<SimpleItem> albums) {
        return svgService.generateMusicDashboard(
                new MusicDashboardData(NO_TRACK, artists, albums), Map.of(), true, "7 Days", null);
    }

    private static int count(String svg, String text) {
        return (int) Pattern.compile(">" + Pattern.quote(text) + "<").matcher(svg).results().count();
    }

    @Test
    void emptyTopListsShowNoDataInsteadOfBlankColumns() {
        String svg = card(List.of(), List.of());

        assertEquals(2, count(svg, "No Data"), "each empty column shows a neutral No Data label");
    }

    @Test
    void filledTopListsDoNotShowNoData() {
        SimpleItem artist = new SimpleItem("Some Artist", "10 plays", "", "");
        SimpleItem album = new SimpleItem("Some Album", "Album Artist", "", "10 plays");

        String svg = card(List.of(artist), List.of(album));

        assertFalse(svg.contains(">No Data<"));
        assertTrue(svg.contains(">Some Artist<"), "artist title rendered");
        assertTrue(svg.contains(">Some Album<"), "album title rendered");
    }
}
