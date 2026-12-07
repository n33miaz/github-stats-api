package com.n33miaz.stats.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.Duration;

/**
 * Optional OAuth source for WakaTime. Credentials are empty by default, so a
 * deploy without the WAKATIME_OAUTH_* environment variables keeps using the
 * API key path. A personal access token is used as is; otherwise the refresh
 * token of an OAuth app is exchanged for one.
 */
@Component
@ConfigurationProperties(prefix = "wakatime.oauth")
public class WakaTimeOAuthProperties {

    private static final URI DEFAULT_TOKEN_URI = URI.create("https://wakatime.com/oauth/token");

    private String accessToken = "";
    private String clientId = "";
    private String clientSecret = "";
    private String refreshToken = "";
    private String redirectUri = "";
    private String tokenUrl = DEFAULT_TOKEN_URI.toString();
    private Duration attemptTimeout = Duration.ofSeconds(5);
    private Duration exchangeTimeout = Duration.ofSeconds(15);
    private Duration minExchangeInterval = Duration.ofMinutes(1);
    private Duration retryAfterFailure = Duration.ofMinutes(5);
    private Duration renewBefore = Duration.ofMinutes(1);
    private Duration defaultTokenTtl = Duration.ofHours(1);

    public boolean isConfigured() {
        return hasAccessToken() || isRefreshConfigured();
    }

    public boolean hasAccessToken() {
        return StringUtils.hasText(accessToken);
    }

    private boolean isRefreshConfigured() {
        return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret)
                && StringUtils.hasText(refreshToken) && isTokenEndpointConfigured();
    }

    /** The token request carries the client secret and refresh token, so only https is accepted. */
    private boolean isTokenEndpointConfigured() {
        if (!StringUtils.hasText(tokenUrl)) return false;
        try {
            URI uri = URI.create(tokenUrl);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && (!DEFAULT_TOKEN_URI.equals(uri) || StringUtils.hasText(redirectUri));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public String getAccessToken() { return accessToken; }
    public void setAccessToken(String accessToken) { this.accessToken = accessToken; }
    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }
    public String getClientSecret() { return clientSecret; }
    public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
    public String getRefreshToken() { return refreshToken; }
    public void setRefreshToken(String refreshToken) { this.refreshToken = refreshToken; }
    public String getRedirectUri() { return redirectUri; }
    public void setRedirectUri(String redirectUri) { this.redirectUri = redirectUri; }
    public String getTokenUrl() { return tokenUrl; }
    public void setTokenUrl(String tokenUrl) { this.tokenUrl = tokenUrl; }
    public Duration getAttemptTimeout() { return attemptTimeout; }
    public void setAttemptTimeout(Duration attemptTimeout) { this.attemptTimeout = attemptTimeout; }
    public Duration getExchangeTimeout() { return exchangeTimeout; }
    public void setExchangeTimeout(Duration exchangeTimeout) { this.exchangeTimeout = exchangeTimeout; }
    public Duration getMinExchangeInterval() { return minExchangeInterval; }
    public void setMinExchangeInterval(Duration minExchangeInterval) { this.minExchangeInterval = minExchangeInterval; }
    public Duration getRetryAfterFailure() { return retryAfterFailure; }
    public void setRetryAfterFailure(Duration retryAfterFailure) { this.retryAfterFailure = retryAfterFailure; }
    public Duration getRenewBefore() { return renewBefore; }
    public void setRenewBefore(Duration renewBefore) { this.renewBefore = renewBefore; }
    public Duration getDefaultTokenTtl() { return defaultTokenTtl; }
    public void setDefaultTokenTtl(Duration defaultTokenTtl) { this.defaultTokenTtl = defaultTokenTtl; }
}
