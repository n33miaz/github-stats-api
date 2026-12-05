package com.n33miaz.stats.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WakaTimeOAuthPropertiesTest {

    private static Binder binderFor(Map<String, Object> env) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME + "-test", env));
        return new Binder(ConfigurationPropertySources.from(environment.getPropertySources()));
    }

    @Test
    void documentedEnvironmentVariablesBind() {
        Binder binder = binderFor(Map.of(
                "WAKATIME_OAUTH_CLIENT_ID", "id-test",
                "WAKATIME_OAUTH_CLIENT_SECRET", "secret-test",
                "WAKATIME_OAUTH_REFRESH_TOKEN", "refresh-test",
                "WAKATIME_OAUTH_REDIRECT_URI", "https://example.test/callback",
                "WAKATIME_STALE_AFTER", "12h"));

        WakaTimeOAuthProperties properties = binder
                .bindOrCreate("wakatime.oauth", WakaTimeOAuthProperties.class);

        assertThat(properties.getClientId()).isEqualTo("id-test");
        assertThat(properties.getClientSecret()).isEqualTo("secret-test");
        assertThat(properties.getRefreshToken()).isEqualTo("refresh-test");
        assertThat(properties.getRedirectUri()).isEqualTo("https://example.test/callback");
        assertThat(properties.isConfigured()).isTrue();
        assertThat(binder.bind("wakatime.stale-after", Duration.class).get()).isEqualTo(Duration.ofHours(12));
    }

    @Test
    void withoutVariablesOAuthIsNotConfigured() {
        WakaTimeOAuthProperties properties = binderFor(Map.of())
                .bindOrCreate("wakatime.oauth", WakaTimeOAuthProperties.class);

        assertThat(properties.isConfigured()).isFalse();
        assertThat(properties.getTokenUrl()).isEqualTo("https://wakatime.com/oauth/token");
    }
}
