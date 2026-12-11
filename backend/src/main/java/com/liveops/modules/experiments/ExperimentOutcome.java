package com.liveops.modules.experiments;

public enum ExperimentOutcome {
    PASSED,
    FAILED_NOT_REPRODUCED,
    FAILED_RECOVERY_UNVERIFIED,
    PRECONDITION_FAILED,
    TIMED_OUT,
    CANCELLED,
    ERROR
}
