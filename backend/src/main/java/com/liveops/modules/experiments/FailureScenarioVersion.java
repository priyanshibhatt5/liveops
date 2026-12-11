package com.liveops.modules.experiments;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "failure_scenario_versions")
public class FailureScenarioVersion {

    @Id
    private UUID id;

    @Column(name = "scenario_id", nullable = false)
    private UUID scenarioId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "target_service_id", nullable = false)
    private UUID targetServiceId;

    @Column(name = "target_environment", nullable = false, length = 40)
    private String targetEnvironment;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_type", nullable = false, length = 48)
    private ExperimentFailureType failureType;

    @Column(name = "allowlisted_action", nullable = false, length = 80)
    private String allowlistedAction;

    @Column(name = "preconditions_json", nullable = false, columnDefinition = "TEXT")
    private String preconditionsJson;

    @Column(name = "fault_parameters_json", nullable = false, columnDefinition = "TEXT")
    private String faultParametersJson;

    @Column(name = "expected_system_behaviour", nullable = false, columnDefinition = "TEXT")
    private String expectedSystemBehaviour;

    @Column(name = "expected_recovery_behaviour", nullable = false, columnDefinition = "TEXT")
    private String expectedRecoveryBehaviour;

    @Column(name = "resource_limits_json", nullable = false, columnDefinition = "TEXT")
    private String resourceLimitsJson;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds;

    @Column(name = "cleanup_procedure", nullable = false, columnDefinition = "TEXT")
    private String cleanupProcedure;

    @Column(name = "verification_criteria_json", nullable = false, columnDefinition = "TEXT")
    private String verificationCriteriaJson;

    @Column(name = "selected_metrics_json", nullable = false, columnDefinition = "TEXT")
    private String selectedMetricsJson;

    @Column(name = "selected_events_json", nullable = false, columnDefinition = "TEXT")
    private String selectedEventsJson;

    @Column(name = "historical_incident_ids_json", nullable = false, columnDefinition = "TEXT")
    private String historicalIncidentIdsJson;

    @Column(name = "failure_signature", length = 200)
    private String failureSignature;

    @Column(name = "generation_source", nullable = false, length = 48)
    private String generationSource;

    @Column(name = "change_summary", length = 500)
    private String changeSummary;

    @Column(name = "created_by_id")
    private UUID createdById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected FailureScenarioVersion() {
    }

    public FailureScenarioVersion(
            UUID id,
            UUID scenarioId,
            UUID tenantId,
            int versionNumber,
            String title,
            String description,
            UUID targetServiceId,
            String targetEnvironment,
            ExperimentFailureType failureType,
            String allowlistedAction,
            String preconditionsJson,
            String faultParametersJson,
            String expectedSystemBehaviour,
            String expectedRecoveryBehaviour,
            String resourceLimitsJson,
            int timeoutSeconds,
            String cleanupProcedure,
            String verificationCriteriaJson,
            String selectedMetricsJson,
            String selectedEventsJson,
            String historicalIncidentIdsJson,
            String failureSignature,
            String generationSource,
            String changeSummary,
            UUID createdById,
            Instant createdAt
    ) {
        this.id = id;
        this.scenarioId = scenarioId;
        this.tenantId = tenantId;
        this.versionNumber = versionNumber;
        this.title = title;
        this.description = description;
        this.targetServiceId = targetServiceId;
        this.targetEnvironment = targetEnvironment;
        this.failureType = failureType;
        this.allowlistedAction = allowlistedAction;
        this.preconditionsJson = preconditionsJson;
        this.faultParametersJson = faultParametersJson;
        this.expectedSystemBehaviour = expectedSystemBehaviour;
        this.expectedRecoveryBehaviour = expectedRecoveryBehaviour;
        this.resourceLimitsJson = resourceLimitsJson;
        this.timeoutSeconds = timeoutSeconds;
        this.cleanupProcedure = cleanupProcedure;
        this.verificationCriteriaJson = verificationCriteriaJson;
        this.selectedMetricsJson = selectedMetricsJson != null ? selectedMetricsJson : "[]";
        this.selectedEventsJson = selectedEventsJson != null ? selectedEventsJson : "[]";
        this.historicalIncidentIdsJson = historicalIncidentIdsJson != null ? historicalIncidentIdsJson : "[]";
        this.failureSignature = failureSignature;
        this.generationSource = generationSource;
        this.changeSummary = changeSummary;
        this.createdById = createdById;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getScenarioId() { return scenarioId; }
    public UUID getTenantId() { return tenantId; }
    public int getVersionNumber() { return versionNumber; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public UUID getTargetServiceId() { return targetServiceId; }
    public String getTargetEnvironment() { return targetEnvironment; }
    public ExperimentFailureType getFailureType() { return failureType; }
    public String getAllowlistedAction() { return allowlistedAction; }
    public String getPreconditionsJson() { return preconditionsJson; }
    public String getFaultParametersJson() { return faultParametersJson; }
    public String getExpectedSystemBehaviour() { return expectedSystemBehaviour; }
    public String getExpectedRecoveryBehaviour() { return expectedRecoveryBehaviour; }
    public String getResourceLimitsJson() { return resourceLimitsJson; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public String getCleanupProcedure() { return cleanupProcedure; }
    public String getVerificationCriteriaJson() { return verificationCriteriaJson; }
    public String getSelectedMetricsJson() { return selectedMetricsJson; }
    public String getSelectedEventsJson() { return selectedEventsJson; }
    public String getHistoricalIncidentIdsJson() { return historicalIncidentIdsJson; }
    public String getFailureSignature() { return failureSignature; }
    public String getGenerationSource() { return generationSource; }
    public String getChangeSummary() { return changeSummary; }
    public UUID getCreatedById() { return createdById; }
    public Instant getCreatedAt() { return createdAt; }
}
