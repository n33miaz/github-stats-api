package com.n33miaz.stats.limit;

import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;

import java.time.Clock;

/**
 * Counts upstream API calls per provider in fixed one-hour windows. Once the calls of the
 * current hour reach the share not reserved for the owner, only the owner may trigger more.
 */
@Component
public class UpstreamBudget {

    public enum Provider {
        GITHUB, WAKATIME, LASTFM, LISTENBRAINZ
    }

    private static final long HOUR_MILLIS = 3_600_000L;

    private final UsageLimitProperties properties;
    private final Clock clock;
    /** Per provider: current hour since the epoch, calls in it. */
    private final long[][] windows = new long[Provider.values().length][2];

    public UpstreamBudget(UsageLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Counts every request of the client whose URL starts with {@code baseUrl}. */
    public ExchangeFilterFunction meter(Provider provider, String baseUrl) {
        return (request, next) -> {
            if (request.url().toString().startsWith(baseUrl)) {
                record(provider);
            }
            return next.exchange(request);
        };
    }

    public void record(Provider provider) {
        long[] window = windows[provider.ordinal()];
        synchronized (window) {
            roll(window);
            window[1]++;
        }
    }

    public long used(Provider provider) {
        long[] window = windows[provider.ordinal()];
        synchronized (window) {
            roll(window);
            return window[1];
        }
    }

    /** True when the calls left this hour are the owner's reserve. */
    public boolean reservedForOwner(Provider provider) {
        int perHour = properties.upstreamPerHour().getOrDefault(provider, 0);
        if (perHour <= 0) {
            return false;
        }
        return used(provider) >= perHour * (1.0 - properties.ownerReserve());
    }

    private void roll(long[] window) {
        long hour = clock.millis() / HOUR_MILLIS;
        if (window[0] != hour) {
            window[0] = hour;
            window[1] = 0;
        }
    }
}
