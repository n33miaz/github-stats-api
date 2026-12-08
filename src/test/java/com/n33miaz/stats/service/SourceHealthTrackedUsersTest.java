package com.n33miaz.stats.service;

import com.n33miaz.stats.config.StatusProperties;
import com.n33miaz.stats.limit.AllowedUsers;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class SourceHealthTrackedUsersTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(StatusProperties.class, StatusProperties::defaults)
            .withUserConfiguration(AllowedUsers.class, SourceHealthTracker.class);

    @Test
    void tracksTheConfiguredOwnerAndOnlyTheUsersWithinTheCap() {
        context.withPropertyValues("stats.owner=owner-demo", "stats.allowed-users=guest-a,guest-b",
                        "stats.limits.max-users=2")
                .run(running -> {
                    SourceHealthTracker tracker = running.getBean(SourceHealthTracker.class);

                    assertThat(tracker.isOwner("owner-demo")).as("stats.owner").isTrue();
                    assertThat(tracker.isOwner("guest-a")).isTrue();
                    assertThat(tracker.isOwner("guest-b")).as("beyond stats.limits.max-users").isFalse();
                });
    }
}
