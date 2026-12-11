package com.liveops.modules.experiments;

import java.util.Set;

/**
 * Strictly allowlisted failure experiment classes executable in isolated environments.
 * No arbitrary shell commands or dynamic code execution is permitted.
 */
public enum ExperimentFailureType {
    SERVICE_LATENCY("inject_latency", "Reset latency_ms=0 and verify order/component health"),
    HTTP_FAILURE("inject_http_500", "Reset http_500_rate=0.0 and verify HTTP 200 recovery"),
    PAYMENT_TIMEOUT("inject_payment_timeout", "Reset payment_timeout=false and verify payment-service recovery"),
    QUEUE_BACKLOG("inject_queue_backlog", "Reset queue_backlog=false and verify background-worker drain"),
    DB_POOL_STRESS("inject_db_pool_exhaustion", "Reset db_pool_exhaustion=false and verify DB pool connections <= 50%");

    private final String allowlistedAction;
    private final String defaultCleanupProcedure;

    private static final Set<String> ISOLATED_ENVIRONMENTS = Set.of(
            "STAGING", "SANDBOX", "DEMO", "DEVELOPMENT", "DEV", "QA", "TEST"
    );

    ExperimentFailureType(String allowlistedAction, String defaultCleanupProcedure) {
        this.allowlistedAction = allowlistedAction;
        this.defaultCleanupProcedure = defaultCleanupProcedure;
    }

    public String getAllowlistedAction() {
        return allowlistedAction;
    }

    public String getDefaultCleanupProcedure() {
        return defaultCleanupProcedure;
    }

    public static boolean isIsolatedEnvironmentAllowed(String environment) {
        if (environment == null || environment.isBlank()) {
            return false;
        }
        String normalized = environment.trim().toUpperCase();
        if (normalized.contains("PROD")) {
            return false;
        }
        return ISOLATED_ENVIRONMENTS.contains(normalized);
    }
}
