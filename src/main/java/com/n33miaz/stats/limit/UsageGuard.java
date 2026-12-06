package com.n33miaz.stats.limit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

/**
 * Decides, on a cache miss, whether the current request may call an upstream API.
 * <p>
 * Called while the controller builds its response, on the request thread. Work outside a
 * request (the scheduled warm-up) runs for the owner and is always admitted. Requests that
 * name no user only reach owner-configured content and count as the owner.
 */
@Component
public class UsageGuard {

    static final String COUNTED_ATTRIBUTE = UsageGuard.class.getName() + ".counted";
    private static final long MINUTE_MILLIS = 60_000L;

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
     *         placeholder output: the remaining budget of {@code provider} is the owner's.
     * @throws UsageLimitExceededException when the requester is over its per-minute limit
     */
    public boolean admit(UpstreamBudget.Provider provider) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return true;
        }
        HttpServletRequest request = attributes.getRequest();
        String user = requester(request);
        boolean owner = user == null || users.isOwner(user);
        if (!owner && budget.reservedForOwner(provider)) {
            return false;
        }
        if (request.getAttribute(COUNTED_ATTRIBUTE) == null) {
            request.setAttribute(COUNTED_ATTRIBUTE, Boolean.TRUE);
            if (!owner) {
                acquire("ip:" + clientAddress(request), properties.ipRequestsPerMinute());
            }
            String key = owner ? users.owner() : user.toLowerCase(Locale.ROOT);
            acquire("user:" + key, properties.userRequestsPerMinute());
        }
        return true;
    }

    /** The fetch when {@code guard} admits it, else an error that leads to the cached fallback. */
    public static <T> Mono<T> gate(UsageGuard guard, UpstreamBudget.Provider provider, Mono<T> fetch) {
        return guard == null || guard.admit(provider) ? fetch
                : Mono.error(new IllegalStateException("upstream budget reserved for the owner"));
    }

    private void acquire(String key, int perMinute) {
        if (perMinute <= 0) {
            return;
        }
        long now = clock.millis();
        long[] window = windows.get(key, k -> new long[] { now, 0 });
        long retryAfterMillis;
        synchronized (window) {
            if (now - window[0] >= MINUTE_MILLIS) {
                window[0] = now;
                window[1] = 0;
            }
            if (window[1] < perMinute) {
                window[1]++;
                return;
            }
            retryAfterMillis = window[0] + MINUTE_MILLIS - now;
        }
        throw new UsageLimitExceededException(Math.max(1, (retryAfterMillis + 999) / 1000));
    }

    private static String requester(HttpServletRequest request) {
        for (String param : AllowedUsers.USER_PARAMS) {
            String value = request.getParameter(param);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String clientAddress(HttpServletRequest request) {
        String header = properties.clientIpHeader();
        String forwarded = header == null || header.isBlank() ? null : request.getHeader(header);
        if (forwarded != null && !forwarded.isBlank()) {
            String[] hops = forwarded.split(",");
            return hops[hops.length - 1].strip();
        }
        return request.getRemoteAddr();
    }
}
