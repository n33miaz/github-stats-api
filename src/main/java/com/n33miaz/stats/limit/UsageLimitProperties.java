package com.n33miaz.stats.limit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.EnumMap;
import java.util.Map;

/**
 * Limits on responses that need an upstream call, and the upstream budget kept for the
 * owner. Defaults come from docs/capacity.md; a limit of 0 disables it.
 *
 * @param userRequestsPerMinute cache-missing requests per minute for one user
 * @param ipRequestsPerMinute   cache-missing requests per minute from one client address,
 *                              never applied to the owner
 * @param ownerReserve          share of each hourly upstream budget only the owner may spend
 * @param upstreamPerHour       upstream calls per hour allowed per provider; unset providers
 *                              keep their default
 * @param clientIpHeader        header with the client address set by the proxy in front; its
 *                              last entry is used, and without it the peer address
 * @param trackedClients        users and addresses whose request counts are kept at once
 * @param rejectOwnerOverLimit  answer 429 to the owner too; off by default, because anyone can
 *                              name the owner, so over the limit the owner gets cached cards
 */
@ConfigurationProperties(prefix = "stats.limits")
public record UsageLimitProperties(
        @DefaultValue("30") int userRequestsPerMinute,
        @DefaultValue("60") int ipRequestsPerMinute,
        @DefaultValue("0.5") double ownerReserve,
        Map<UpstreamBudget.Provider, Integer> upstreamPerHour,
        @DefaultValue("X-Forwarded-For") String clientIpHeader,
        @DefaultValue("10000") int trackedClients,
        @DefaultValue("false") boolean rejectOwnerOverLimit) {

    public static final Map<UpstreamBudget.Provider, Integer> DEFAULT_UPSTREAM_PER_HOUR = Map.of(
            UpstreamBudget.Provider.GITHUB, 2_500,
            UpstreamBudget.Provider.WAKATIME, 18_000,
            UpstreamBudget.Provider.LASTFM, 1_800,
            UpstreamBudget.Provider.LISTENBRAINZ, 1_800);

    public UsageLimitProperties {
        Map<UpstreamBudget.Provider, Integer> merged = new EnumMap<>(DEFAULT_UPSTREAM_PER_HOUR);
        if (upstreamPerHour != null) {
            merged.putAll(upstreamPerHour);
        }
        upstreamPerHour = Map.copyOf(merged);
        if (!Double.isFinite(ownerReserve)) {
            throw new IllegalArgumentException("stats.limits.owner-reserve must be a finite number");
        }
        ownerReserve = Math.min(1.0, Math.max(0.0, ownerReserve));
    }

    /** The defaults, as bound when no {@code stats.limits.*} property is set. */
    public static UsageLimitProperties defaults() {
        return new UsageLimitProperties(30, 60, 0.5, null, "X-Forwarded-For", 10_000, false);
    }
}
