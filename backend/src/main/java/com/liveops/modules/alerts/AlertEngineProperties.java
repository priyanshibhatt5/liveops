package com.liveops.modules.alerts;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "liveops.alerts")
public record AlertEngineProperties(
        int correlationWindowMinutes
) {
}
