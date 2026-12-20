package com.n33miaz.stats.service;

import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Locale;

/** Routes the music card to the source chosen by {@code music.source}: listenbrainz (default) or lastfm. */
@Service
public class MusicService implements MusicSource {

    public static final String LISTENBRAINZ = "listenbrainz";
    public static final String LASTFM = "lastfm";

    private final MusicSource source;

    public MusicService(LastFmService lastFm, ListenBrainzService listenBrainz,
            @Value("${music.source:" + LISTENBRAINZ + "}") String sourceName) {
        String name = sourceName == null || sourceName.isBlank()
                ? LISTENBRAINZ : sourceName.trim().toLowerCase(Locale.ROOT);
        this.source = switch (name) {
            case LISTENBRAINZ -> listenBrainz;
            case LASTFM -> lastFm;
            default -> throw new IllegalArgumentException(
                    "music.source must be " + LISTENBRAINZ + " or " + LASTFM + ", got: " + sourceName);
        };
    }

    MusicSource source() {
        return source;
    }

    @Override
    public Mono<MusicDashboardData> getDashboardData(String username, String period) {
        return source.getDashboardData(username, period);
    }

    @Override
    public Mono<Void> refreshDashboardData(String username, String period) {
        return source.refreshDashboardData(username, period);
    }

    @Override
    public String profileUrl(String username) {
        return source.profileUrl(username);
    }
}
