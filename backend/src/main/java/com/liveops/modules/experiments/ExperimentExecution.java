package com.liveops.modules.experiments;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "experiment_executions")
public class ExperimentExecution {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "scenario_id", nullable = false)
    private UUID scenarioId;

    @Column(name = "scenario_version_id", nullable = false)
    private UUID scenarioVersionId;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "target_service_id", nullable = false)
    private UUID targetServiceId;

    @Column(name = "target_environment", nullable = false, length = 40)
    private String targetEnvironment;

    @Column(name = "target_base_url", nullable = false, length = 500)
    private String targetBaseUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_type", nullable = false, length = 48)
    private ExperimentFailureType failureType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExperimentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(length = 48)
    private ExperimentOutcome outcome;

    @Column(name = "failure_reproduced", nullable = false)
    private boolean failureReproduced;

    @Column(name = "recovery_verified", nullable = false)
    private boolean recoveryVerified;

    @Column(name = "cleanup_verified", nullable = false)
    private boolean cleanupVerified;

    @Column(name = "started_by_id")
    private UUID startedById;

    @Column(name = "cancelled_by_id")
    private UUID cancelledById;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "before_metrics_json", columnDefinition = "TEXT")
    private String beforeMetricsJson;

    @Column(name = "during_metrics_json", columnDefinition = "TEXT")
    private String duringMetricsJson;

    @Column(name = "after_metrics_json", columnDefinition = "TEXT")
    private String afterMetricsJson;

    @Column(name = "metrics_delta_json", columnDefinition = "TEXT")
    private String metricsDeltaJson;

    @Column(name = "criteria_evaluation_json", columnDefinition = "TEXT")
    private String criteriaEvaluationJson;

    @Column(name = "execution_logs_json", nullable = false, columnDefinition = "TEXT")
    private String executionLogsJson;

    @Column(name = "evidence_summary", columnDefinition = "TEXT")
    private String evidenceSummary;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ExperimentExecution() {
    }

    public ExperimentExecution(
            UUID id,
            UUID tenantId,
            UUID scenarioId,
            UUID scenarioVersionId,
            int versionNumber,
            UUID targetServiceId,
            String targetEnvironment,
            String targetBaseUrl,
            ExperimentFailureType failureType,
            UUID startedById,
            Instant startedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.scenarioId = scenarioId;
        this.scenarioVersionId = scenarioVersionId;
        this.versionNumber = versionNumber;
        this.targetServiceId = targetServiceId;
        this.targetEnvironment = targetEnvironment;
        this.targetBaseUrl = targetBaseUrl;
        this.failureType = failureType;
        this.status = ExperimentStatus.RUNNING;
        this.startedById = startedById;
        this.startedAt = startedAt;
        this.executionLogsJson = "[]";
        this.createdAt = startedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getScenarioId() { return scenarioId; }
    public UUID getScenarioVersionId() { return scenarioVersionId; }
    public int getVersionNumber() { return versionNumber; }
    public UUID getTargetServiceId() { return targetServiceId; }
    public String getTargetEnvironment() { return targetEnvironment; }
    public String getTargetBaseUrl() { return targetBaseUrl; }
    public ExperimentFailureType getFailureType() { return failureType; }
    public ExperimentStatus getStatus() { return status; }
    public ExperimentOutcome getOutcome() { return outcome; }
    public boolean isFailureReproduced() { return failureReproduced; }
    public boolean isRecoveryVerified() { return recoveryVerified; }
    public boolean isCleanupVerified() { return cleanupVerified; }
    public UUID getStartedById() { return startedById; }
    public UUID getCancelledById() { return cancelledById; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getDurationMs() { return durationMs; }
    public String getBeforeMetricsJson() { return beforeMetricsJson; }
    public String getDuringMetricsJson() { return duringMetricsJson; }
    public String getAfterMetricsJson() { return afterMetricsJson; }
    public String getMetricsDeltaJson() { return metricsDeltaJson; }
    public String getCriteriaEvaluationJson() { return criteriaEvaluationJson; }
    public String getExecutionLogsJson() { return executionLogsJson; }
    public String getEvidenceSummary() { return evidenceSummary; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }

    public void updateProgress(String executionLogsJson, String beforeMetricsJson, String duringMetricsJson) {
        if (executionLogsJson != null) this.executionLogsJson = executionLogsJson;
        if (beforeMetricsJson != null) this.beforeMetricsJson = beforeMetricsJson;
        if (duringMetricsJson != null) this.duringMetricsJson = duringMetricsJson;
    }

    public void finish(
            ExperimentStatus status,
            ExperimentOutcome outcome,
            boolean failureReproduced,
            boolean recoveryVerified,
            boolean cleanupVerified,
            String beforeMetricsJson,
            String duringMetricsJson,
            String afterMetricsJson,
            String metricsDeltaJson,
            String criteriaEvaluationJson,
            String executionLogsJson,
            String evidenceSummary,
            String errorMessage,
            UUID cancelledById,
            Instant completedAt
    ) {
        this.status = status;
        this.outcome = outcome;
        this.failureReproduced = failureReproduced;
        this.recoveryVerified = recoveryVerified;
        this.cleanupVerified = cleanupVerified;
        this.beforeMetricsJson = beforeMetricsJson;
        this.duringMetricsJson = duringMetricsJson;
        this.afterMetricsJson = afterMetricsJson;
        this.metricsDeltaJson = metricsDeltaJson;
        this.criteriaEvaluationJson = criteriaEvaluationJson;
        this.executionLogsJson = executionLogsJson != null ? executionLogsJson : "[]";
        this.evidenceSummary = evidenceSummary;
        this.errorMessage = errorMessage != null && errorMessage.length() > 1000
                ? errorMessage.substring(0, 1000)
                : errorMessage;
        this.cancelledById = cancelledById;
        this.completedAt = completedAt;
        this.durationMs = Math.max(0L, completedAt.toEpochMilli() - this.startedAt.toEpochMilli());
    }
}
