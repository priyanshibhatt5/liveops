package com.liveops.domain;

public enum IncidentSource {
    HEALTH_CHECK,
    WEBHOOK,
    ALERTMANAGER,
    TELEMETRY_ALERT,
    ANOMALY_DETECTION,
    MANUAL
}
