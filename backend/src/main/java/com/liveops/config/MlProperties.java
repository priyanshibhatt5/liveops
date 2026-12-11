package com.liveops.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "liveops.ml")
public record MlProperties(
        boolean enabled,
        String baseUrl,
        String sharedSecret,
        int connectTimeoutMs,
        int readTimeoutMs,
        int circuitBreakerFailureThreshold,
        int circuitBreakerOpenSeconds
) {
    public MlProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://127.0.0.1:8090";
        }
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = 1000;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = 6000;
        }
        if (circuitBreakerFailureThreshold <= 0) {
            circuitBreakerFailureThreshold = 3;
        }
        if (circuitBreakerOpenSeconds <= 0) {
            circuitBreakerOpenSeconds = 30;
        }
    }
}
