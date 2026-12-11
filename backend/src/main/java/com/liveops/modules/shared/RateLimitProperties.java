package com.liveops.modules.shared;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "liveops.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int requestsPerMinute
) {
}
