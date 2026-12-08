package com.n33miaz.stats.service;

import com.n33miaz.stats.service.LastFmService.MusicDashboardData;
import reactor.core.publisher.Mono;

/** Where the music card gets its listening data from. */
public interface MusicSource {

    Mono<MusicDashboardData> getDashboardData(String username, String period);

    Mono<Void> refreshDashboardData(String username, String period);

    /** Public profile page the card links to. */
    String profileUrl(String username);
}
