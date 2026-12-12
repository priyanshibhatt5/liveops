package com.liveops.modules.remediation;

public enum RemediationStatus {
    PENDING_APPROVAL,
    APPROVED,
    REJECTED,
    RUNNING,
    COMPLETED,
    FAILED,
    TIMED_OUT,
    CANCELLED,
    ROLLED_BACK
}
