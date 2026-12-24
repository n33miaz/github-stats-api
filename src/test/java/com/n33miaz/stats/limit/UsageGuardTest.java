package com.n33miaz.stats.limit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UsageGuardTest {

    private static final UpstreamBudget.Provider GITHUB = UpstreamBudget.Provider.GITHUB;

    private final MutableClock clock = new MutableClock();

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void requestsAboveThePerAddressLimitGet429WithRetryAfter() {
        UsageLimitProperties properties = limits(30, 2, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();
        clock.advance(Duration.ofSeconds(20));

        assertThatThrownBy(() -> admit(guard, "guest-demo", "10.0.0.1"))
                .isInstanceOfSatisfying(UsageLimitExceededException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(40));

        clock.advance(Duration.ofSeconds(40));
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();
    }

    @Test
    void userOverItsLimitGetsCachedCardsFromAnyAddress() {
        UsageLimitProperties properties = limits(2, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();
        assertThat(admit(guard, "guest-demo", "10.0.0.2")).isTrue();
        assertThat(admit(guard, "Guest-Demo", "10.0.0.3")).isFalse();

        clock.advance(Duration.ofMinutes(1));
        assertThat(admit(guard, "guest-demo", "10.0.0.4")).isTrue();
    }

    @Test
    void severalMissesOfOneRequestCountOnce() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        bind("guest-demo", "10.0.0.1");
        assertThat(guard.admit(GITHUB)).isTrue();
        assertThat(guard.admit(UpstreamBudget.Provider.WAKATIME)).isTrue();
        assertThat(guard.admit(UpstreamBudget.Provider.LASTFM)).isTrue();
    }

    @Test
    void ownerIsNotLimitedByOtherUsersTraffic() {
        UsageLimitProperties properties = limits(3, 3, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-a,guest-b", properties, budget);

        for (String user : new String[] { "guest-a", "guest-a", "guest-b" }) {
            assertThat(admit(guard, user, "198.51.100.7")).isTrue();
        }
        assertThatThrownBy(() -> admit(guard, "guest-b", "198.51.100.7"))
                .isInstanceOf(UsageLimitExceededException.class);
        exhaust(budget, properties);
        assertThat(admit(guard, "guest-b", "203.0.113.9")).isFalse();

        for (int i = 0; i < 3; i++) {
            assertThat(admit(guard, "owner-demo", "198.51.100.7")).isTrue();
        }
    }

    @Test
    void otherUsersSkipUpstreamOnceOnlyTheOwnerReserveIsLeft() {
        UsageLimitProperties properties = limits(30, 60, Map.of(GITHUB, 100));
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);

        for (int i = 0; i < 49; i++) {
            budget.record(GITHUB);
        }
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();

        budget.record(GITHUB);
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isFalse();
        assertThat(admit(guard, "owner-demo", "10.0.0.1")).isTrue();

        clock.advance(Duration.ofHours(1));
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).isTrue();
    }

    @Test
    void defaultsKeepServingTheOwnerAlone() {
        UsageLimitProperties properties = UsageLimitProperties.defaults();
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = new UsageGuard(new AllowedUsers(AllowedUsers.DEFAULT_USER, "", AllowedUsers.DEFAULT_MAX_USERS),
                budget, properties, clock);

        exhaust(budget, properties);
        for (int i = 1; i < properties.userRequestsPerMinute(); i++) {
            assertThat(admit(guard, AllowedUsers.DEFAULT_USER, "198.51.100.7")).isTrue();
        }
        bind(null, "198.51.100.7");
        assertThat(guard.admit(GITHUB)).as("request without a user parameter counts as the owner").isTrue();
    }

    @Test
    void ownerOverItsLimitGetsCachedCardsInsteadOf429() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "owner-demo", "198.51.100.7")).isTrue();
        assertThat(admit(guard, "owner-demo", "198.51.100.7")).isFalse();
        assertThat(guard.admit(UpstreamBudget.Provider.WAKATIME)).as("same request, same answer").isFalse();
    }

    @Test
    void ownerOverItsLimitGets429WhenConfigured() {
        UsageLimitProperties properties = new UsageLimitProperties(1, 60, 0.5, Map.of(), "X-Forwarded-For", 100,
                true);
        UsageGuard guard = guard("owner-demo", properties, budget(properties));

        assertThat(admit(guard, "owner-demo", "198.51.100.7")).isTrue();
        assertThatThrownBy(() -> admit(guard, "owner-demo", "198.51.100.7"))
                .isInstanceOf(UsageLimitExceededException.class);
    }

    @Test
    void namingTheOwnerNextToAnotherUserDoesNotOpenTheReserve() {
        UsageLimitProperties properties = limits(30, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);
        exhaust(budget, properties);

        bind("owner-demo", "10.0.0.1").addParameter("waka_user", "guest-demo");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind("owner-demo", "10.0.0.1").addParameter("username", "owner-demo");
        assertThat(guard.admit(GITHUB)).isFalse();
    }

    @Test
    void bracketedUserParametersCountLikeTheNamesTheControllerReceives() {
        UsageLimitProperties properties = limits(30, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);
        exhaust(budget, properties);

        bind(null, "10.0.0.1").addParameter("username[]", "guest-demo");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind("owner-demo", "10.0.0.1").addParameter("waka_user[]", "guest-demo");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind(null, "10.0.0.1").addParameter("username[]", "owner-demo", "guest-demo");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind(null, "10.0.0.1").addParameter("username[]", "owner-demo");
        assertThat(guard.admit(GITHUB)).isTrue();
    }

    @Test
    void ownerValuesAheadOfAGuestStillChargeTheGuest() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-a,guest-b", properties, budget(properties));
        assertThat(admit(guard, "guest-a", "10.0.0.1")).isTrue();
        assertThat(admit(guard, "guest-b", "10.0.0.1")).isTrue();

        MockHttpServletRequest request = bind("owner-demo", "10.0.0.2");
        request.addParameter("username[]", "owner-demo");
        request.addParameter("waka_user", "guest-a");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind(null, "10.0.0.3").addParameter("username[]", "owner-demo", "guest-b");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind("owner-demo", "10.0.0.4").addParameter("username", "owner-demo");
        assertThat(guard.admit(GITHUB)).isTrue();
        assertThat(admit(guard, "owner-demo", "10.0.0.5")).as("owner bucket untouched").isTrue();
    }

    @Test
    void everyGuestNamedByARequestIsHeldToItsOwnLimit() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-a,guest-b", properties, budget(properties));
        assertThat(admit(guard, "guest-b", "10.0.0.1")).isTrue();

        bind("guest-a", "10.0.0.2").addParameter("waka_user", "guest-b");
        assertThat(guard.admit(UpstreamBudget.Provider.WAKATIME)).isFalse();
        assertThat(guard.admit(GITHUB)).as("same request, same answer").isFalse();
    }

    @Test
    void aRequestNamingTwoGuestsChargesEachGuestAndTheAddressOnce() {
        UsageLimitProperties properties = limits(2, 2, Map.of());
        UsageGuard guard = guard("owner-demo,guest-a,guest-b", properties, budget(properties));

        bind("guest-a", "10.0.0.1").addParameter("waka_user", "guest-b");
        assertThat(guard.admit(GITHUB)).isTrue();
        assertThat(guard.admit(UpstreamBudget.Provider.WAKATIME)).isTrue();
        assertThat(admit(guard, "guest-demo", "10.0.0.1")).as("address charged once").isTrue();

        for (String user : new String[] { "guest-a", "guest-b" }) {
            assertThat(admit(guard, user, "10.0.0.2")).as(user + " charged once").isTrue();
            assertThat(admit(guard, user, "10.0.0.3")).as(user + " at its limit").isFalse();
        }
    }

    @Test
    void aGuestNamedAfterADeniedOneIsStillCharged() {
        UsageLimitProperties properties = limits(2, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-a,guest-b", properties, budget(properties));
        assertThat(admit(guard, "guest-a", "10.0.0.1")).isTrue();
        assertThat(admit(guard, "guest-a", "10.0.0.1")).isTrue();

        bind("guest-a", "10.0.0.2").addParameter("waka_user", "guest-b");
        assertThat(guard.admit(GITHUB)).as("guest-a over its limit").isFalse();

        assertThat(admit(guard, "guest-b", "10.0.0.3")).as("one slot left").isTrue();
        assertThat(admit(guard, "guest-b", "10.0.0.3")).as("denied request took the other").isFalse();
    }

    @Test
    void aGuestNamedByTwoParametersIsChargedOnce() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        bind("guest-demo", "10.0.0.1").addParameter("waka_user", "Guest-Demo");
        assertThat(guard.admit(GITHUB)).isTrue();
    }

    @Test
    void ownerNamedUnderBothSpellingsStaysTheOwner() {
        UsageLimitProperties properties = limits(30, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);
        exhaust(budget, properties);

        bind("owner-demo", "10.0.0.1").addParameter("username[]", "owner-demo");
        assertThat(guard.admit(GITHUB)).isTrue();

        bind("owner-demo", "10.0.0.2").addParameter("username[]", "guest-demo");
        assertThat(guard.admit(GITHUB)).isFalse();

        bind(null, "10.0.0.3").addParameter("username", "owner-demo", "owner-demo");
        assertThat(guard.admit(GITHUB)).isFalse();
    }

    @Test
    void wakaTimeKeyOwnerCountsAsTheOwnerOnlyAsWakaUser() {
        UsageLimitProperties properties = limits(30, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = new UsageGuard(new AllowedUsers("owner-demo,owner-waka", "", 10, "owner-waka"), budget,
                properties, clock);
        exhaust(budget, properties);

        bind("owner-demo", "10.0.0.1").addParameter("waka_user", "owner-waka");
        assertThat(guard.admit(GITHUB)).isTrue();
        assertThat(admit(guard, "owner-waka", "10.0.0.1")).isFalse();
    }

    @Test
    void aNameThatOnlyFoldsToTheOwnerIsNeitherAllowedNorTheOwner() {
        UsageLimitProperties properties = limits(30, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        AllowedUsers users = new AllowedUsers("kevin-demo", "", 10);
        UsageGuard guard = new UsageGuard(users, budget, properties, clock);
        exhaust(budget, properties);

        // U+212A (Kelvin sign) lower-cases to an ASCII k but is another GitHub name
        String lookalike = "\u212Aevin-demo";
        assertThat(users.isAllowed(lookalike)).isFalse();
        assertThat(users.isOwner("username", lookalike)).isFalse();
        assertThat(users.isAllowed("KEVIN-demo")).isTrue();
        assertThat(admit(guard, lookalike, "10.0.0.1")).isFalse();
        assertThat(admit(guard, "kevin-demo", "10.0.0.1")).isTrue();
    }

    @Test
    void theWakaTimeAliasIsNeverAnAllowedUser() {
        AllowedUsers users = new AllowedUsers("current,owner-demo", "current", 10);

        assertThat(users.owner()).isEqualTo("owner-demo");
        assertThat(users.isAllowed("current")).isFalse();
    }

    @Test
    void workOutsideARequestIsAlwaysAdmitted() {
        UsageLimitProperties properties = limits(1, 60, Map.of());
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);
        exhaust(budget, properties);

        for (int i = 0; i < 5; i++) {
            assertThat(guard.admit(GITHUB)).isTrue();
        }
    }

    @Test
    void clientAddressIsTheLastForwardedHop() {
        UsageLimitProperties properties = limits(0, 1, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "guest-demo", "192.0.2.1, 10.0.0.1")).isTrue();
        assertThat(admit(guard, "guest-demo", "192.0.2.2, 10.0.0.2")).isTrue();
        assertThatThrownBy(() -> admit(guard, "guest-demo", "192.0.2.3, 10.0.0.2"))
                .isInstanceOf(UsageLimitExceededException.class);
    }

    @Test
    void clientAddressIsTheLastHopAcrossMultipleForwardedHeaders() {
        UsageLimitProperties properties = limits(0, 1, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        bind("guest-demo", "192.0.2.1").addHeader("X-Forwarded-For", "10.0.0.1");
        assertThat(guard.admit(GITHUB)).isTrue();

        bind("guest-demo", "192.0.2.2").addHeader("X-Forwarded-For", "10.0.0.1");
        assertThatThrownBy(() -> guard.admit(GITHUB)).isInstanceOf(UsageLimitExceededException.class);
    }

    @Test
    void forwardedHeaderWithoutAUsableHopFallsBackToThePeerAddress() {
        UsageLimitProperties properties = limits(0, 1, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "guest-demo", ",")).isTrue();
        assertThatThrownBy(() -> admit(guard, "guest-demo", "192.0.2.1, "))
                .isInstanceOf(UsageLimitExceededException.class);
    }

    @Test
    void emptyLastForwardedHopFallsBackToThePeerAddress() {
        UsageLimitProperties properties = limits(0, 1, Map.of());
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget(properties));

        assertThat(admit(guard, "guest-demo", "192.0.2.1,")).isTrue();
        assertThatThrownBy(() -> admit(guard, "guest-demo", "192.0.2.2,"))
                .isInstanceOf(UsageLimitExceededException.class);
    }

    @Test
    void guestCallsAdmittedTogetherCannotSpendTheOwnerReserve() {
        UsageLimitProperties properties = limits(30, 60, Map.of(GITHUB, 10));
        UpstreamBudget budget = budget(properties);
        UsageGuard guard = guard("owner-demo,guest-demo", properties, budget);
        var client = org.springframework.web.reactive.function.client.WebClient.builder()
                .exchangeFunction(request -> reactor.core.publisher.Mono.just(
                        org.springframework.web.reactive.function.client.ClientResponse
                                .create(org.springframework.http.HttpStatus.OK).build()))
                .filter(budget.meter(GITHUB, "http://api.example.test/"))
                .build();
        var call = client.get().uri("http://api.example.test/x").retrieve().toBodilessEntity();
        for (int i = 0; i < 4; i++) {
            budget.record(GITHUB);
        }

        bind("guest-demo", "10.0.0.1");
        var first = UsageGuard.gate(guard, GITHUB, call);
        bind("guest-demo", "10.0.0.2");
        var second = UsageGuard.gate(guard, GITHUB, call);

        first.block();
        assertThatThrownBy(second::block).matches(UsageGuard::skipped);
        assertThat(budget.used(GITHUB)).isEqualTo(5);

        bind("owner-demo", "10.0.0.3");
        UsageGuard.gate(guard, GITHUB, call).block();
        assertThat(budget.used(GITHUB)).isEqualTo(6);
    }

    @Test
    void meterCountsOnlyRequestsToTheProviderBaseUrl() {
        UpstreamBudget budget = budget(UsageLimitProperties.defaults());
        var client = org.springframework.web.reactive.function.client.WebClient.builder()
                .exchangeFunction(request -> reactor.core.publisher.Mono.just(
                        org.springframework.web.reactive.function.client.ClientResponse
                                .create(org.springframework.http.HttpStatus.OK).build()))
                .filter(budget.meter(UpstreamBudget.Provider.LASTFM, "http://api.example.test/2.0/"))
                .build();

        client.get().uri("http://api.example.test/2.0/?method=user.getrecenttracks").retrieve().toBodilessEntity()
                .block();
        client.get().uri("http://images.example.test/cover.jpg").retrieve().toBodilessEntity().block();

        assertThat(budget.used(UpstreamBudget.Provider.LASTFM)).isEqualTo(1);
    }

    static UsageLimitProperties limits(int perUser, int perIp, Map<UpstreamBudget.Provider, Integer> perHour) {
        return new UsageLimitProperties(perUser, perIp, 0.5, perHour, "X-Forwarded-For", 100, false);
    }

    private UsageGuard guard(String allowed, UsageLimitProperties properties, UpstreamBudget budget) {
        return new UsageGuard(new AllowedUsers(allowed, "", 10), budget, properties, clock);
    }

    private UpstreamBudget budget(UsageLimitProperties properties) {
        return new UpstreamBudget(properties, clock);
    }

    private static void exhaust(UpstreamBudget budget, UsageLimitProperties properties) {
        for (UpstreamBudget.Provider provider : UpstreamBudget.Provider.values()) {
            for (int i = 0; i < properties.upstreamPerHour().get(provider); i++) {
                budget.record(provider);
            }
        }
    }

    /** One request for {@code user} from {@code forwardedFor}, asking for one GitHub call. */
    private static boolean admit(UsageGuard guard, String user, String forwardedFor) {
        bind(user, forwardedFor);
        return guard.admit(GITHUB);
    }

    private static MockHttpServletRequest bind(String user, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/stats");
        if (user != null) {
            request.addParameter("username", user);
        }
        request.addHeader("X-Forwarded-For", forwardedFor);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return request;
    }

    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-01T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
