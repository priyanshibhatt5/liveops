package com.liveops.modules.remediation;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "remediation_executions")
public class RemediationExecution {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "runbook_id")
    private UUID runbookId;

    @Column(name = "incident_id")
    private UUID incidentId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 48)
    private RemediationActionType actionType;

    @Column(name = "target_component", nullable = false, length = 80)
    private String targetComponent;

    @Column(name = "target_base_url", nullable = false, length = 500)
    private String targetBaseUrl;

    @Column(name = "input_parameters_json", nullable = false, columnDefinition = "TEXT")
    private String inputParametersJson;

    @Column(name = "requires_approval", nullable = false)
    private boolean requiresApproval;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RemediationStatus status;

    @Column(name = "requested_by_id")
    private UUID requestedById;

    @Column(name = "requested_by_email", length = 160)
    private String requestedByEmail;

    @Column(name = "approved_by_id")
    private UUID approvedById;

    @Column(name = "approved_by_email", length = 160)
    private String approvedByEmail;

    @Column(name = "approval_comment", length = 500)
    private String approvalComment;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds;

    @Column(name = "command_succeeded", nullable = false)
    private boolean commandSucceeded;

    @Column(name = "recovery_verified", nullable = false)
    private boolean recoveryVerified;

    @Column(name = "rollback_supported", nullable = false)
    private boolean rollbackSupported;

    @Column(name = "rollback_executed", nullable = false)
    private boolean rollbackExecuted;

    @Column(name = "rollback_state_json", columnDefinition = "TEXT")
    private String rollbackStateJson;

    @Column(name = "before_health_json", columnDefinition = "TEXT")
    private String beforeHealthJson;

    @Column(name = "after_health_json", columnDefinition = "TEXT")
    private String afterHealthJson;

    @Column(name = "execution_logs_json", nullable = false, columnDefinition = "TEXT")
    private String executionLogsJson;

    @Column(name = "result_summary", columnDefinition = "TEXT")
    private String resultSummary;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RemediationExecution() {
    }

    public RemediationExecution(
            UUID id,
            UUID tenantId,
            UUID runbookId,
            UUID incidentId,
            UUID serviceId,
            RemediationActionType actionType,
            String targetComponent,
            String targetBaseUrl,
            String inputParametersJson,
            boolean requiresApproval,
            RemediationStatus status,
            UUID requestedById,
            String requestedByEmail,
            int maxRetries,
            int timeoutSeconds,
            boolean rollbackSupported,
            String executionLogsJson,
            Instant now
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.runbookId = runbookId;
        this.incidentId = incidentId;
        this.serviceId = serviceId;
        this.actionType = actionType;
        this.targetComponent = targetComponent;
        this.targetBaseUrl = targetBaseUrl;
        this.inputParametersJson = inputParametersJson != null ? inputParametersJson : "{}";
        this.requiresApproval = requiresApproval;
        this.status = status;
        this.requestedById = requestedById;
        this.requestedByEmail = requestedByEmail;
        this.maxRetries = maxRetries;
        this.timeoutSeconds = timeoutSeconds;
        this.rollbackSupported = rollbackSupported;
        this.executionLogsJson = executionLogsJson != null ? executionLogsJson : "[]";
        this.createdAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getRunbookId() { return runbookId; }
    public UUID getIncidentId() { return incidentId; }
    public UUID getServiceId() { return serviceId; }
    public RemediationActionType getActionType() { return actionType; }
    public String getTargetComponent() { return targetComponent; }
    public String getTargetBaseUrl() { return targetBaseUrl; }
    public String getInputParametersJson() { return inputParametersJson; }
    public boolean isRequiresApproval() { return requiresApproval; }
    public RemediationStatus getStatus() { return status; }
    public UUID getRequestedById() { return requestedById; }
    public String getRequestedByEmail() { return requestedByEmail; }
    public UUID getApprovedById() { return approvedById; }
    public String getApprovedByEmail() { return approvedByEmail; }
    public String getApprovalComment() { return approvalComment; }
    public Instant getApprovedAt() { return approvedAt; }
    public int getAttemptCount() { return attemptCount; }
    public int getMaxRetries() { return maxRetries; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public boolean isCommandSucceeded() { return commandSucceeded; }
    public boolean isRecoveryVerified() { return recoveryVerified; }
    public boolean isRollbackSupported() { return rollbackSupported; }
    public boolean isRollbackExecuted() { return rollbackExecuted; }
    public String getRollbackStateJson() { return rollbackStateJson; }
    public String getBeforeHealthJson() { return beforeHealthJson; }
    public String getAfterHealthJson() { return afterHealthJson; }
    public String getExecutionLogsJson() { return executionLogsJson; }
    public String getResultSummary() { return resultSummary; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getDurationMs() { return durationMs; }
    public Instant getCreatedAt() { return createdAt; }

    public void approve(UUID approverId, String approverEmail, String comment, Instant now) {
        this.approvedById = approverId;
        this.approvedByEmail = approverEmail;
        this.approvalComment = comment;
        this.approvedAt = now;
        this.status = RemediationStatus.APPROVED;
    }

    public void reject(UUID approverId, String approverEmail, String comment, Instant now) {
        this.approvedById = approverId;
        this.approvedByEmail = approverEmail;
        this.approvalComment = comment;
        this.approvedAt = now;
        this.status = RemediationStatus.REJECTED;
        this.completedAt = now;
        this.resultSummary = "Remediation rejected: " + (comment != null ? comment : "No reason provided");
    }

    public void markRunning(Instant startedAt, String executionLogsJson) {
        this.status = RemediationStatus.RUNNING;
        this.startedAt = startedAt;
        if (executionLogsJson != null) {
            this.executionLogsJson = executionLogsJson;
        }
    }

    public void updateProgress(int attemptCount, String beforeHealthJson, String executionLogsJson) {
        this.attemptCount = attemptCount;
        if (beforeHealthJson != null) this.beforeHealthJson = beforeHealthJson;
        if (executionLogsJson != null) this.executionLogsJson = executionLogsJson;
    }

    public void finish(
            RemediationStatus status,
            int attemptCount,
            boolean commandSucceeded,
            boolean recoveryVerified,
            String rollbackStateJson,
            String beforeHealthJson,
            String afterHealthJson,
            String executionLogsJson,
            String resultSummary,
            String errorMessage,
            Instant completedAt
    ) {
        this.status = status;
        this.attemptCount = attemptCount;
        this.commandSucceeded = commandSucceeded;
        this.recoveryVerified = recoveryVerified;
        if (rollbackStateJson != null) this.rollbackStateJson = rollbackStateJson;
        if (beforeHealthJson != null) this.beforeHealthJson = beforeHealthJson;
        if (afterHealthJson != null) this.afterHealthJson = afterHealthJson;
        this.executionLogsJson = executionLogsJson != null ? executionLogsJson : "[]";
        this.resultSummary = resultSummary;
        this.errorMessage = errorMessage != null && errorMessage.length() > 1000
                ? errorMessage.substring(0, 1000)
                : errorMessage;
        this.completedAt = completedAt;
        if (this.startedAt != null) {
            this.durationMs = Math.max(0L, completedAt.toEpochMilli() - this.startedAt.toEpochMilli());
        }
    }

    public void markRolledBack(String afterHealthJson, String executionLogsJson, String summary) {
        this.status = RemediationStatus.ROLLED_BACK;
        this.rollbackExecuted = true;
        if (afterHealthJson != null) this.afterHealthJson = afterHealthJson;
        if (executionLogsJson != null) this.executionLogsJson = executionLogsJson;
        this.resultSummary = summary;
    }
}
