package com.liveops.modules.deployments;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "liveops.github")
public record GitHubProperties(
        String apiBaseUrl,
        String oauthAuthorizeUrl,
        String oauthTokenUrl,
        String oauthClientId,
        String oauthClientSecret,
        String appSlug
) {
    public String effectiveApiBaseUrl() {
        return apiBaseUrl != null && !apiBaseUrl.isBlank() ? apiBaseUrl.trim() : "https://api.github.com";
    }

    public String effectiveOauthAuthorizeUrl() {
        return oauthAuthorizeUrl != null && !oauthAuthorizeUrl.isBlank()
                ? oauthAuthorizeUrl.trim()
                : "https://github.com/login/oauth/authorize";
    }

    public String effectiveOauthTokenUrl() {
        return oauthTokenUrl != null && !oauthTokenUrl.isBlank()
                ? oauthTokenUrl.trim()
                : "https://github.com/login/oauth/access_token";
    }
}
