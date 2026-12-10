package com.liveops.domain;

public enum IncidentEventType {
    CREATED,
    ACKNOWLEDGED,
    ASSIGNED,
    RESOLVED,
    ALERT_CORRELATED,
    ESCALATED,
    SLA_BREACHED,
    STATUS_CHANGED,
    CHAT_MESSAGE
}
