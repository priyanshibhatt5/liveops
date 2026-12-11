package com.liveops.modules.experiments;

import jakarta.validation.constraints.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RegressionDtos {

    private RegressionDtos() {
    }

    public record PreconditionsSpec(
            String targetHealthEndpoint,
            double maxBaselineErrorRatePct,
            double maxBaselineLatencyMs,
            boolean requireHealthyStart
    ) {}

    public record FaultParametersSpec(
            @Min(0) @Max(10000) Integer latencyMs,
            @DecimalMin("0.0") @DecimalMax("1.0") Double http500Rate,
            Boolean paymentTimeout,
            Boolean dbPoolExhaustion,
            Boolean queueBacklog,
            @Min(1) @Max(60) int faultDurationSeconds,
            @Min(1) @Max(25) int probeRequests,
            String targetComponent
    ) {}

    public record ResourceLimitsSpec(
            @Min(1) @Max(5) int maxConcurrentProbes,
            @Min(1) @Max(25) int maxProbeRequests,
            @Min(0) @Max(10000) int maxLatencyInjectedMs,
            @DecimalMin("0.0") @DecimalMax("1.0") double maxFaultRate,
            @Min(1) @Max(100) int cpuBudgetPct,
            @Min(64) @Max(2048) int memoryLimitMb
    ) {}

    public record VerificationCriteriaSpec(
            boolean requireFailureReproduced,
            boolean requireRecoveryVerified,
            boolean requireFaultResetVerified,
            double minErrorRateDeltaPct,
            double minLatencyDeltaMs,
            double maxPostCleanupErrorRatePct,
            double maxPostCleanupLatencyMs,
            @Min(1) @Max(30) int recoveryGraceSeconds
    ) {}

    public record SelectedMetricEvidence(
            String metricName,
            double peakValue,
            double baselineValue,
            String unit,
            Instant recordedAt
    ) {}

    public record SelectedEventEvidence(
            UUID eventId,
            String eventType,
            String actorName,
            String message,
            Instant createdAt
    ) {}

    public record MetricSnapshotView(
            boolean healthy,
            int healthHttpStatus,
            double errorRatePct,
            double avgLatencyMs,
            double dbPoolUsagePct,
            int queueDepth,
            int probeTotal,
            int probeFailures,
            List<String> activeFaults,
            Map<String, Double> serviceMetrics,
            Instant capturedAt
    ) {}

    public record MetricsDeltaView(
            double errorRateDeltaPct,
            double latencyDeltaMs,
            double dbPoolDeltaPct,
            int queueDepthDelta,
            double postCleanupErrorRatePct,
            double postCleanupLatencyMs
    ) {}

    public record CriteriaEvaluationView(
            boolean failureReproduced,
            boolean cleanupVerified,
            boolean recoveryVerified,
            boolean passed,
            List<String> checksPassed,
            List<String> checksFailed,
            String summary
    ) {}

    public record ExecutionLogEntry(
            Instant timestamp,
            String phase,
            String level,
            String message
    ) {}

    public record GenerateScenarioRequest(
            @Size(max = 40) String targetEnvironment,
            ExperimentFailureType failureTypeOverride,
            @Size(max = 200) String customTitle
    ) {}

    public record CreateScenarioRequest(
            @NotNull UUID targetServiceId,
            UUID sourceIncidentId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 2000) String description,
            @NotNull ExperimentFailureType failureType,
            @NotBlank @Size(max = 40) String targetEnvironment,
            PreconditionsSpec preconditions,
            FaultParametersSpec faultParameters,
            @NotBlank @Size(max = 1000) String expectedSystemBehaviour,
            @NotBlank @Size(max = 1000) String expectedRecoveryBehaviour,
            ResourceLimitsSpec resourceLimits,
            @Min(5) @Max(120) int timeoutSeconds,
            @Size(max = 500) String cleanupProcedure,
            VerificationCriteriaSpec verificationCriteria
    ) {}

    public record UpdateScenarioRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 2000) String description,
            @NotNull ExperimentFailureType failureType,
            @NotBlank @Size(max = 40) String targetEnvironment,
            PreconditionsSpec preconditions,
            @NotNull FaultParametersSpec faultParameters,
            @NotBlank @Size(max = 1000) String expectedSystemBehaviour,
            @NotBlank @Size(max = 1000) String expectedRecoveryBehaviour,
            ResourceLimitsSpec resourceLimits,
            @Min(5) @Max(120) int timeoutSeconds,
            @Size(max = 500) String cleanupProcedure,
            VerificationCriteriaSpec verificationCriteria,
            @Size(max = 500) String changeSummary
    ) {}

    public record ApproveScenarioRequest(
            @Size(max = 500) String comment
    ) {}

    public record CloneScenarioRequest(
            UUID targetServiceId,
            @Size(max = 40) String targetEnvironment,
            @Size(max = 200) String title
    ) {}

    public record ExecuteScenarioRequest(
            Integer versionNumber,
            @Size(max = 500) String executionTargetBaseUrl
    ) {}

    public record FailureScenarioVersionView(
            UUID id,
            UUID scenarioId,
            int versionNumber,
            String title,
            String description,
            UUID targetServiceId,
            String targetEnvironment,
            ExperimentFailureType failureType,
            String allowlistedAction,
            PreconditionsSpec preconditions,
            FaultParametersSpec faultParameters,
            String expectedSystemBehaviour,
            String expectedRecoveryBehaviour,
            ResourceLimitsSpec resourceLimits,
            int timeoutSeconds,
            String cleanupProcedure,
            VerificationCriteriaSpec verificationCriteria,
            List<SelectedMetricEvidence> selectedMetrics,
            List<SelectedEventEvidence> selectedEvents,
            List<UUID> historicalIncidentIds,
            String failureSignature,
            String generationSource,
            String changeSummary,
            UUID createdById,
            Instant createdAt
    ) {}

    public record FailureScenarioView(
            UUID id,
            UUID tenantId,
            UUID sourceIncidentId,
            UUID targetServiceId,
            String targetServiceName,
            String title,
            ExperimentFailureType failureType,
            String targetEnvironment,
            ScenarioStatus status,
            int latestVersion,
            Integer verifiedVersion,
            Instant verifiedAt,
            UUID lastExecutionId,
            ExperimentOutcome lastOutcome,
            String failureSignature,
            List<UUID> historicalIncidentIds,
            UUID clonedFromScenarioId,
            int reuseCount,
            UUID reviewedById,
            Instant reviewedAt,
            String reviewComment,
            Instant createdAt,
            Instant updatedAt,
            FailureScenarioVersionView currentVersion,
            List<FailureScenarioVersionView> versions
    ) {}

    public record ExperimentExecutionView(
            UUID id,
            UUID tenantId,
            UUID scenarioId,
            String scenarioTitle,
            UUID scenarioVersionId,
            int versionNumber,
            UUID targetServiceId,
            String targetServiceName,
            String targetEnvironment,
            String targetBaseUrl,
            ExperimentFailureType failureType,
            ExperimentStatus status,
            ExperimentOutcome outcome,
            boolean failureReproduced,
            boolean recoveryVerified,
            boolean cleanupVerified,
            UUID startedById,
            UUID cancelledById,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            MetricSnapshotView beforeMetrics,
            MetricSnapshotView duringMetrics,
            MetricSnapshotView afterMetrics,
            MetricsDeltaView metricsDelta,
            CriteriaEvaluationView criteriaEvaluation,
            List<ExecutionLogEntry> executionLogs,
            String evidenceSummary,
            String errorMessage
    ) {}

    public record RegressionSuiteSummaryView(
            long totalScenarios,
            long candidateCount,
            long approvedCount,
            long verifiedCount,
            long archivedCount,
            long totalExecutions,
            long passedExecutions,
            long coveredServiceCount
    ) {}
}
