package com.n33miaz.stats.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WakaTimeOAuthPropertiesTest {

    private static Binder binderFor(Map<String, Object> env) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new SystemEnvironmentPropertySource(
                "test-" + StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
        return new Binder(ConfigurationPropertySources.from(sources));
    }

    @Test
    void onlyHttpsTokenUrlIsConfigured() {
        WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties();
        properties.setClientId("id-test");
        properties.setClientSecret("secret-test");
        properties.setRefreshToken("refresh-test");

        for (String url : new String[]{"http://example.test/token", "example.test/token", "https://bad url", "", null}) {
            properties.setTokenUrl(url);
            assertThat(properties.isConfigured()).as(url).isFalse();
        }
        properties.setTokenUrl("HTTPS://example.test/token");
        assertThat(properties.isConfigured()).isTrue();
    }

    @Test
    void defaultTokenUrlRequiresRedirectUri() {
        WakaTimeOAuthProperties properties = new WakaTimeOAuthProperties();
        properties.setClientId("id-test");
        properties.setClientSecret("secret-test");
        properties.setRefreshToken("refresh-test");

        assertThat(properties.isConfigured()).isFalse();
        properties.setRedirectUri("  ");
        assertThat(properties.isConfigured()).isFalse();
        properties.setRedirectUri("https://example.test/callback");
        assertThat(properties.isConfigured()).isTrue();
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
    void personalAccessTokenAloneConfiguresOAuth() {
        WakaTimeOAuthProperties properties = binderFor(Map.of("WAKATIME_OAUTH_ACCESS_TOKEN", "personal-test"))
                .bindOrCreate("wakatime.oauth", WakaTimeOAuthProperties.class);

        assertThat(properties.getAccessToken()).isEqualTo("personal-test");
        assertThat(properties.hasAccessToken()).isTrue();
        assertThat(properties.isConfigured()).isTrue();
    }

    @Test
    void withoutVariablesOAuthIsNotConfigured() {
        WakaTimeOAuthProperties properties = binderFor(Map.of())
                .bindOrCreate("wakatime.oauth", WakaTimeOAuthProperties.class);

        assertThat(properties.isConfigured()).isFalse();
        assertThat(properties.getTokenUrl()).isEqualTo("https://wakatime.com/oauth/token");
    }
}
