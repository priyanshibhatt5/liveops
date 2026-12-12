package com.liveops.modules.remediation;

import com.liveops.modules.experiments.RegressionDtos.MetricSnapshotView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RemediationDtos {

    private RemediationDtos() {
    }

    public record AllowlistedActionCatalogItem(
            RemediationActionType actionType,
            String displayName,
            boolean riskyByDefault,
            boolean rollbackSupported,
            boolean safeToRetry,
            String description,
            Map<String, String> inputSchema
    ) {}

    public record ConfigureRunbookRemediationRequest(
            @NotNull RemediationActionType actionType,
            Map<String, Object> defaultParameters,
            Boolean requiresApproval,
            @Min(5) @Max(120) Integer timeoutSeconds,
            @Min(0) @Max(3) Integer maxRetries,
            @Size(max = 48) String rollbackActionType,
            Boolean allowProduction
    ) {}

    public record RequestRemediationRequest(
            UUID runbookId,
            UUID incidentId,
            @NotNull UUID serviceId,
            @NotNull RemediationActionType actionType,
            @Size(max = 80) String targetComponent,
            @Size(max = 500) String targetBaseUrl,
            Map<String, Object> inputParameters,
            Boolean requiresApprovalOverride,
            @Min(5) @Max(120) Integer timeoutSeconds,
            @Min(0) @Max(3) Integer maxRetries,
            Boolean executeImmediatelyIfApproved
    ) {}

    public record RemediationApprovalRequest(
            @Size(max = 500) String comment,
            Boolean executeAfterApproval
    ) {}

    public record RemediationLogEntry(
            Instant timestamp,
            String phase,
            String level,
            String message
    ) {}

    public record RemediationExecutionView(
            UUID id,
            UUID tenantId,
            UUID runbookId,
            String runbookTitle,
            UUID incidentId,
            UUID serviceId,
            String serviceName,
            RemediationActionType actionType,
            String targetComponent,
            String targetBaseUrl,
            Map<String, Object> inputParameters,
            boolean requiresApproval,
            RemediationStatus status,
            UUID requestedById,
            String requestedByEmail,
            UUID approvedById,
            String approvedByEmail,
            String approvalComment,
            Instant approvedAt,
            int attemptCount,
            int maxRetries,
            int timeoutSeconds,
            boolean commandSucceeded,
            boolean recoveryVerified,
            boolean rollbackSupported,
            boolean rollbackExecuted,
            Map<String, Object> rollbackState,
            MetricSnapshotView beforeHealth,
            MetricSnapshotView afterHealth,
            List<RemediationLogEntry> executionLogs,
            String resultSummary,
            String errorMessage,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            Instant createdAt
    ) {}

    public record ActionSuccessStat(
            RemediationActionType actionType,
            long totalRuns,
            long completedAndVerified,
            long failedRuns,
            long timedOutRuns,
            long cancelledRuns,
            long rolledBackRuns,
            Double recoverySuccessRatePct
    ) {}

    public record RemediationStatsSummaryView(
            long totalExecutions,
            long pendingApprovalCount,
            long completedVerifiedCount,
            long failedOrTimedOutCount,
            long rolledBackCount,
            Double overallSuccessRatePct,
            List<ActionSuccessStat> byAction
    ) {}
}
