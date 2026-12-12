package com.liveops.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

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
        List<String> corsAllowedOrigins,
        String previousJwtSecret,
        String encryptionKey,
        String previousEncryptionKey
) {
    @ConstructorBinding
    public AppProperties {
    }

    public AppProperties(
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
        this(
                jwtSecret,
                jwtExpirationMs,
                healthCheckEnabled,
                allowPrivateHealthUrls,
                kafkaEnabled,
                redisEnabled,
                outboxRelayEnabled,
                slaSchedulerEnabled,
                corsAllowedOrigins,
                null,
                null,
                null
        );
    }
}
