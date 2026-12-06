package com.n33miaz.stats.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class MusicServiceTest {

    private final LastFmService lastFm = mock(LastFmService.class);
    private final ListenBrainzService listenBrainz = mock(ListenBrainzService.class);

    @Test
    void listenBrainzIsTheDefault() {
        assertThat(new MusicService(lastFm, listenBrainz, "").source()).isSameAs(listenBrainz);
        assertThat(new MusicService(lastFm, listenBrainz, null).source()).isSameAs(listenBrainz);
    }

    @Test
    void sourceIsChosenByName() {
        assertThat(new MusicService(lastFm, listenBrainz, " LastFM ").source()).isSameAs(lastFm);
        assertThat(new MusicService(lastFm, listenBrainz, "listenbrainz").source()).isSameAs(listenBrainz);
    }

    @Test
    void unknownSourceFailsAtStartup() {
        assertThatThrownBy(() -> new MusicService(lastFm, listenBrainz, "spotify"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
