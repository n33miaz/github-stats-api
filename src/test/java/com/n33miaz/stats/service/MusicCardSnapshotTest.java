package com.n33miaz.stats.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The music card must look the same whichever source feeds it. The snapshot was rendered by the
 * Last.fm code before the music sources were split, from the fixed week in {@link MusicFixtures}.
 * Only the profile link is passed in, so it is the same constant here for both sources.
 */
class MusicCardSnapshotTest {

    private static final String LINK = "https://music.example.test/profile/";

    private final SvgService svg = new SvgService(Clock.systemUTC());

    private static String snapshot() throws IOException {
        return new String(new ClassPathResource("snapshots/music-7day.svg").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    private String render(MusicSource source) {
        LastFmService.MusicDashboardData data = source.getDashboardData(MusicFixtures.USER, "7day").block();
        return svg.generateMusicDashboard(data, new HashMap<>(), false, "7 Days", LINK);
    }

    @Test
    void lastFmCardMatchesSnapshot() throws IOException {
        assertThat(render(MusicFixtures.lastFm())).isEqualTo(snapshot());
    }

    @Test
    void listenBrainzCardMatchesSnapshot() throws IOException {
        assertThat(render(MusicFixtures.listenBrainz())).isEqualTo(snapshot());
    }

    @Test
    void eachSourceLinksToItsOwnProfile() {
        assertThat(MusicFixtures.listenBrainz().profileUrl("ignored"))
                .isEqualTo("https://listenbrainz.org/user/" + MusicFixtures.USER + "/");
        assertThat(MusicFixtures.lastFm().profileUrl(MusicFixtures.USER))
                .isEqualTo("https://www.last.fm/user/" + MusicFixtures.USER);
    }
}
