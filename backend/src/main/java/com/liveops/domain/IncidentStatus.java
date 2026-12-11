package com.liveops.domain;

public enum IncidentStatus {
    OPEN,
    ACKNOWLEDGED,
    INVESTIGATING,
    RESOLVED;

    public boolean isActive() {
        return this == OPEN || this == ACKNOWLEDGED || this == INVESTIGATING;
    }

    public boolean canTransitionTo(IncidentStatus target) {
        if (target == null || target == this) {
            return false;
        }
        return switch (this) {
            case OPEN -> target == ACKNOWLEDGED || target == INVESTIGATING || target == RESOLVED;
            case ACKNOWLEDGED -> target == INVESTIGATING || target == RESOLVED;
            case INVESTIGATING -> target == RESOLVED;
            case RESOLVED -> target == OPEN;
        };
    }
}
