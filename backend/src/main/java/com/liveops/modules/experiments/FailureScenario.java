package com.liveops.modules.experiments;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "failure_scenarios")
public class FailureScenario {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "source_incident_id")
    private UUID sourceIncidentId;

    @Column(name = "target_service_id", nullable = false)
    private UUID targetServiceId;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_type", nullable = false, length = 48)
    private ExperimentFailureType failureType;

    @Column(name = "target_environment", nullable = false, length = 40)
    private String targetEnvironment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ScenarioStatus status;

    @Column(name = "latest_version", nullable = false)
    private int latestVersion;

    @Column(name = "verified_version")
    private Integer verifiedVersion;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "last_execution_id")
    private UUID lastExecutionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_outcome", length = 48)
    private ExperimentOutcome lastOutcome;

    @Column(name = "failure_signature", length = 200)
    private String failureSignature;

    @Column(name = "historical_incident_ids_json", nullable = false, columnDefinition = "TEXT")
    private String historicalIncidentIdsJson;

    @Column(name = "cloned_from_scenario_id")
    private UUID clonedFromScenarioId;

    @Column(name = "reuse_count", nullable = false)
    private int reuseCount;

    @Column(name = "created_by_id")
    private UUID createdById;

    @Column(name = "reviewed_by_id")
    private UUID reviewedById;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_comment", length = 500)
    private String reviewComment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FailureScenario() {
    }

    public FailureScenario(
            UUID id,
            UUID tenantId,
            UUID sourceIncidentId,
            UUID targetServiceId,
            String title,
            ExperimentFailureType failureType,
            String targetEnvironment,
            ScenarioStatus status,
            int latestVersion,
            String failureSignature,
            String historicalIncidentIdsJson,
            UUID clonedFromScenarioId,
            UUID createdById,
            Instant now
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.sourceIncidentId = sourceIncidentId;
        this.targetServiceId = targetServiceId;
        this.title = title;
        this.failureType = failureType;
        this.targetEnvironment = targetEnvironment;
        this.status = status;
        this.latestVersion = latestVersion;
        this.failureSignature = failureSignature;
        this.historicalIncidentIdsJson = historicalIncidentIdsJson != null ? historicalIncidentIdsJson : "[]";
        this.clonedFromScenarioId = clonedFromScenarioId;
        this.reuseCount = 0;
        this.createdById = createdById;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getSourceIncidentId() { return sourceIncidentId; }
    public UUID getTargetServiceId() { return targetServiceId; }
    public String getTitle() { return title; }
    public ExperimentFailureType getFailureType() { return failureType; }
    public String getTargetEnvironment() { return targetEnvironment; }
    public ScenarioStatus getStatus() { return status; }
    public int getLatestVersion() { return latestVersion; }
    public Integer getVerifiedVersion() { return verifiedVersion; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public UUID getLastExecutionId() { return lastExecutionId; }
    public ExperimentOutcome getLastOutcome() { return lastOutcome; }
    public String getFailureSignature() { return failureSignature; }
    public String getHistoricalIncidentIdsJson() { return historicalIncidentIdsJson; }
    public UUID getClonedFromScenarioId() { return clonedFromScenarioId; }
    public int getReuseCount() { return reuseCount; }
    public UUID getCreatedById() { return createdById; }
    public UUID getReviewedById() { return reviewedById; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getReviewComment() { return reviewComment; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void applyNewVersion(
            String title,
            ExperimentFailureType failureType,
            String targetEnvironment,
            int nextVersion,
            Instant now
    ) {
        this.title = title;
        this.failureType = failureType;
        this.targetEnvironment = targetEnvironment;
        this.latestVersion = nextVersion;
        if (this.status == ScenarioStatus.VERIFIED) {
            // Re-verification is required whenever scenario definition changes
            this.status = ScenarioStatus.CANDIDATE;
            this.reviewedById = null;
            this.reviewedAt = null;
            this.reviewComment = "Edited to v" + nextVersion + "; requires re-review & execution verification";
        }
        this.updatedAt = now;
    }

    public void approve(UUID reviewerId, String comment, Instant now) {
        if (this.status == ScenarioStatus.ARCHIVED) {
            throw new IllegalStateException("Archived scenarios cannot be approved");
        }
        this.status = ScenarioStatus.APPROVED;
        this.reviewedById = reviewerId;
        this.reviewedAt = now;
        this.reviewComment = comment;
        this.updatedAt = now;
    }

    public void archive(Instant now) {
        this.status = ScenarioStatus.ARCHIVED;
        this.updatedAt = now;
    }

    public void recordExecutionResult(UUID executionId, int versionNumber, ExperimentOutcome outcome, Instant now) {
        this.lastExecutionId = executionId;
        this.lastOutcome = outcome;
        if (outcome == ExperimentOutcome.PASSED && (this.status == ScenarioStatus.APPROVED || this.status == ScenarioStatus.VERIFIED)) {
            this.status = ScenarioStatus.VERIFIED;
            this.verifiedVersion = versionNumber;
            this.verifiedAt = now;
        }
        this.updatedAt = now;
    }

    public void incrementReuse(Instant now) {
        this.reuseCount += 1;
        this.updatedAt = now;
    }
}
