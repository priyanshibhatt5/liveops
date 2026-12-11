package com.liveops.modules.telemetry;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "liveops.telemetry")
public record TelemetryProperties(
        int maxBatchSize,
        int metricRetentionDays,
        int logRetentionDays,
        int alertRetentionDays,
        int anomalyRetentionDays,
        boolean cleanupEnabled
) {
}
