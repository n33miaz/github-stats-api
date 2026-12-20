package com.n33miaz.stats.limit;

import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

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

    /** Reactor context key of the calls made for a request that is not the owner's. */
    static final String GUEST_CALL = UpstreamBudget.class.getName() + ".guest";

    private static final long HOUR_MILLIS = 3_600_000L;

    private final UsageLimitProperties properties;
    private final Clock clock;
    /** Per provider: current hour since the epoch, calls in it. */
    private final long[][] windows = new long[Provider.values().length][2];

    public UpstreamBudget(UsageLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /** Whether the current upstream call is subject to the guest budget reserve. */
    public static boolean isGuestCall(ContextView context) {
        return context.hasKey(GUEST_CALL);
    }

    /**
     * Marks the calls of {@code fetch} as guest calls when {@code guest} is set. Apply it inside a
     * cached or shared publisher, whose upstream may outlive its subscribers and their context.
     */
    public static <T> Mono<T> attribute(Mono<T> fetch, boolean guest) {
        return guest ? fetch.contextWrite(context -> context.put(GUEST_CALL, true)) : fetch;
    }

    /**
     * Counts every request of the client whose URL starts with {@code baseUrl}, and skips those
     * of a guest once only the owner's reserve is left.
     */
    public ExchangeFilterFunction meter(Provider provider, String baseUrl) {
        return (request, next) -> {
            if (!request.url().toString().startsWith(baseUrl)) {
                return next.exchange(request);
            }
            return Mono.deferContextual(context -> {
                if (!isGuestCall(context)) {
                    record(provider);
                } else if (!recordForGuest(provider)) {
                    return Mono.error(UsageGuard.skippedCall());
                }
                return next.exchange(request);
            });
        };
    }

    public void record(Provider provider) {
        long[] window = windows[provider.ordinal()];
        synchronized (window) {
            roll(window);
            window[1]++;
        }
    }

    /** Checks the reserve and counts the call in one step, so concurrent guests cannot pass it. */
    private boolean recordForGuest(Provider provider) {
        long[] window = windows[provider.ordinal()];
        synchronized (window) {
            if (reservedForOwner(provider)) {
                return false;
            }
            record(provider);
            return true;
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
