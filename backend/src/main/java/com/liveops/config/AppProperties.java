package com.liveops.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "liveops")
public record AppProperties(
        String jwtSecret,
        long jwtExpirationMs,
        boolean healthCheckEnabled,
        boolean allowPrivateHealthUrls,
        boolean kafkaEnabled,
        boolean redisEnabled,
        boolean outboxRelayEnabled,
        boolean slaSchedulerEnabled,
        List<String> corsAllowedOrigins
) {
}
