package com.n33miaz.stats.limit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class UsageLimitPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(UsageLimitProperties.class)
    static class Config {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void unsetPropertiesBindToTheDocumentedDefaults() {
        runner.run(context -> assertThat(context.getBean(UsageLimitProperties.class))
                .isEqualTo(UsageLimitProperties.defaults()));
    }

    @Test
    void oneProviderCanBeChangedAndTheOthersKeepTheirDefault() {
        runner.withPropertyValues("stats.limits.upstream-per-hour.lastfm=500", "stats.limits.owner-reserve=2",
                "stats.limits.user-requests-per-minute=0").run(context -> {
                    UsageLimitProperties properties = context.getBean(UsageLimitProperties.class);

                    assertThat(properties.upstreamPerHour()).containsEntry(UpstreamBudget.Provider.LASTFM, 500)
                            .containsEntry(UpstreamBudget.Provider.GITHUB, 2_500)
                            .containsEntry(UpstreamBudget.Provider.WAKATIME, 18_000);
                    assertThat(properties.ownerReserve()).isEqualTo(1.0);
                    assertThat(properties.userRequestsPerMinute()).isZero();
                });
    }

    @Test
    void ownerReserveMustBeAFiniteNumber() {
        for (String value : new String[] { "NaN", "Infinity" }) {
            runner.withPropertyValues("stats.limits.owner-reserve=" + value)
                    .run(context -> assertThat(context).hasFailed());
        }
    }
}
