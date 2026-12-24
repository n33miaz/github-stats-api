package com.n33miaz.stats.limit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Decides, on a cache miss, whether the current request may call an upstream API. A request is
 * the owner's only when every user it names is the owner.
 * <p>
 * Called while the controller builds its response, on the request thread. Work outside a
 * request (the scheduled warm-up) runs for the owner and is always admitted. Requests that
 * name no user only reach owner-configured content and count as the owner.
 */
@Component
public class UsageGuard {

    static final String ADMITTED_ATTRIBUTE = UsageGuard.class.getName() + ".admitted";
    private static final long MINUTE_MILLIS = 60_000L;
    private static final int DEFAULT_CALLS_PER_FETCH = 12;

    @Value("${stats.limits.calls-per-fetch:12}")
    private int callsPerFetch = DEFAULT_CALLS_PER_FETCH;

    private final AllowedUsers users;
    private final UpstreamBudget budget;
    private final UsageLimitProperties properties;
    private final Clock clock;
    private final Cache<String, long[]> windows;

    public UsageGuard(AllowedUsers users, UpstreamBudget budget, UsageLimitProperties properties, Clock clock) {
        this.users = users;
        this.budget = budget;
        this.properties = properties;
        this.clock = clock;
        this.windows = Caffeine.newBuilder()
                .expireAfterAccess(Duration.ofMinutes(2))
                .maximumSize(Math.max(1, properties.trackedClients()))
                .build();
    }

    /**
     * @return false when the call must be skipped so that the caller serves its cached or
     *         placeholder output: the remaining budget of {@code provider} is the owner's, or
     *         a named user is over the per-minute limit
     * @throws UsageLimitExceededException when the client address of a non-owner request is over
     *         its per-minute limit, or the owner is and {@code reject-owner-over-limit} is set
     */
    public boolean admit(UpstreamBudget.Provider provider) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return true;
        }
        HttpServletRequest request = attributes.getRequest();
        Set<String> guests = guests(request);
        if (!guests.isEmpty() && budget.reservedForOwner(provider)) {
            return false;
        }
        if (request.getAttribute(ADMITTED_ATTRIBUTE) instanceof Boolean admitted) {
            return admitted;
        }
        if (!guests.isEmpty()) {
            long addressWait = acquire("ip:" + clientAddress(request), properties.ipRequestsPerMinute());
            if (addressWait > 0) {
                throw new UsageLimitExceededException(addressWait);
            }
        }
        // anyone can name a user in a URL, so that user's limit must not break the user's images
        long userWait = 0;
        for (String user : guests.isEmpty() ? Set.of(users.owner()) : guests) {
            userWait = Math.max(userWait, acquire("user:" + user, properties.userRequestsPerMinute()));
        }
        if (userWait > 0 && guests.isEmpty() && properties.rejectOwnerOverLimit()) {
            throw new UsageLimitExceededException(userWait);
        }
        request.setAttribute(ADMITTED_ATTRIBUTE, userWait == 0);
        return userWait == 0;
    }

    /** The fetch when {@code guard} admits it, else an error that leads to the cached fallback. */
    public static <T> Mono<T> gate(UsageGuard guard, UpstreamBudget.Provider provider, Mono<T> fetch) {
        if (guard == null) {
            return fetch;
        }
        if (!guard.admit(provider)) {
            return Mono.error(skippedCall());
        }
        return UpstreamBudget.attribute(fetch, guard.guestRequest());
    }

    /** An independent call allowance for a single multi-call upstream fetch. */
    public static FetchBudget newFetch(UsageGuard guard) {
        return new FetchBudget(guard == null ? DEFAULT_CALLS_PER_FETCH : Math.max(1, guard.callsPerFetch));
    }

    public static final class FetchBudget {
        private final int limit;
        private final AtomicInteger calls = new AtomicInteger();

        private FetchBudget(int limit) {
            this.limit = limit;
        }

        /** Skip further calls when exhausted, keeping results already collected. */
        public <T> Mono<T> call(Mono<T> fetch) {
            return Mono.defer(() -> calls.getAndIncrement() < limit ? fetch : Mono.empty());
        }
    }

    static RuntimeException skippedCall() {
        return new Skipped();
    }

    private boolean guestRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && !guests(attributes.getRequest()).isEmpty();
    }

    /** True for the error of a call that was never made, which says nothing about the source. */
    public static boolean skipped(Throwable error) {
        return error instanceof Skipped;
    }

    /** Allows upstream error fallbacks to leave skipped calls for the cache fallback. */
    public static boolean notSkipped(Throwable error) {
        return !skipped(error);
    }

    private static final class Skipped extends RuntimeException {
        private Skipped() {
            super("upstream call skipped by the usage limits", null, false, false);
        }
    }

    /** Seconds until the next slot of {@code key}, or 0 when this request took one. */
    private long acquire(String key, int perMinute) {
        if (perMinute <= 0) {
            return 0;
        }
        long now = clock.millis();
        long[] window = windows.get(key, k -> new long[] { now, 0 });
        synchronized (window) {
            if (now - window[0] >= MINUTE_MILLIS) {
                window[0] = now;
                window[1] = 0;
            }
            if (window[1] < perMinute) {
                window[1]++;
                return 0;
            }
            return Math.max(1, (window[0] + MINUTE_MILLIS - now + 999) / 1000);
        }
    }

    /** The distinct users this request names that are not the owner; empty for an owner request. */
    private Set<String> guests(HttpServletRequest request) {
        Set<String> guests = new LinkedHashSet<>();
        String joined = null;
        for (String param : AllowedUsers.USER_PARAMS) {
            List<String> values = AllowedUsers.requestValues(request, param);
            for (String value : values) {
                if (!users.isOwner(param, value)) {
                    guests.add(AllowedUsers.fold(value));
                }
            }
            // a repeated parameter reaches the controller joined, which is not the owner's name;
            // MVC binds the plain spelling when present and the bracketed one only otherwise
            String[] bound = request.getParameterValues(param);
            if (bound == null) {
                bound = request.getParameterValues(param + AllowedUsers.ARRAY_SUFFIX);
            }
            if (joined == null && bound != null && bound.length > 1) {
                joined = AllowedUsers.fold(String.join(",", bound));
            }
        }
        if (guests.isEmpty() && joined != null) {
            guests.add(joined);
        }
        return guests;
    }

    private String clientAddress(HttpServletRequest request) {
        String header = properties.clientIpHeader();
        String forwarded = null;
        if (header != null && !header.isBlank()) {
            Enumeration<String> values = request.getHeaders(header);
            while (values != null && values.hasMoreElements()) {
                forwarded = values.nextElement();
            }
        }
        if (forwarded != null) {
            String last = forwarded.substring(forwarded.lastIndexOf(',') + 1).strip();
            if (!last.isEmpty()) {
                return last;
            }
        }
        return request.getRemoteAddr();
    }
}
