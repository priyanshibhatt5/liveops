package com.liveops.modules.remediation;

import java.util.List;
import java.util.Map;

/**
 * Predefined, strictly allowlisted remediation actions.
 * Arbitrary shell commands or AI-generated scripts are never accepted or executed.
 */
public enum RemediationActionType {

    RESTART_DEMO_SERVICE(
            "Restart Demo Service",
            true,
            true,
            false,
            "Clear transient faults and reset component state for a non-production service.",
            Map.of(
                    "targetComponent", "string (order-service|payment-service|inventory-service|database|background-worker)",
                    "drainSeconds", "integer (0..10)"
            )
    ),
    PAUSE_CONTROLLED_WORKER(
            "Pause Controlled Worker",
            true,
            true,
            true,
            "Pause background worker job draining safely; supports one-click resume rollback.",
            Map.of(
                    "targetComponent", "string (background-worker)",
                    "maxPauseSeconds", "integer (1..60)"
            )
    ),
    CLEAR_CONTROLLED_TEST_QUEUE(
            "Clear Controlled Test Queue",
            true,
            false,
            true,
            "Drain backlog jobs in a controlled test/demo queue up to maxItemsToDrain.",
            Map.of(
                    "targetComponent", "string (background-worker)",
                    "maxItemsToDrain", "integer (1..500)"
            )
    ),
    SCALE_DEMO_WORKER(
            "Scale Demo Worker",
            true,
            true,
            true,
            "Adjust demo worker replica concurrency within bounded limit [1..10].",
            Map.of(
                    "targetComponent", "string (background-worker)",
                    "targetReplicas", "integer (1..10)"
            )
    ),
    SIMULATED_ROLLBACK(
            "Simulated Release Rollback",
            true,
            true,
            true,
            "Roll back target demo release version to a prior known-good tag and clear faulty config state.",
            Map.of(
                    "targetReleaseVersion", "string (e.g. v1-stable, max 40 chars)"
            )
    ),
    DIAGNOSTIC_HEALTH_CHECK(
            "Diagnostic Health Probe",
            false,
            false,
            true,
            "Read-only baseline/recovery probe capturing live component health & metrics.",
            Map.of(
                    "targetComponent", "string (order-service|payment-service|inventory-service|database|background-worker)"
            )
    );

    private final String displayName;
    private final boolean riskyByDefault;
    private final boolean rollbackSupported;
    private final boolean safeToRetry;
    private final String description;
    private final Map<String, String> inputSchema;

    RemediationActionType(
            String displayName,
            boolean riskyByDefault,
            boolean rollbackSupported,
            boolean safeToRetry,
            String description,
            Map<String, String> inputSchema
    ) {
        this.displayName = displayName;
        this.riskyByDefault = riskyByDefault;
        this.rollbackSupported = rollbackSupported;
        this.safeToRetry = safeToRetry;
        this.description = description;
        this.inputSchema = inputSchema;
    }

    public String getDisplayName() { return displayName; }
    public boolean isRiskyByDefault() { return riskyByDefault; }
    public boolean isRollbackSupported() { return rollbackSupported; }
    public boolean isSafeToRetry() { return safeToRetry; }
    public String getDescription() { return description; }
    public Map<String, String> getInputSchema() { return inputSchema; }

    public static List<String> allowedComponents() {
        return List.of("order-service", "payment-service", "inventory-service", "database", "background-worker");
    }
}
