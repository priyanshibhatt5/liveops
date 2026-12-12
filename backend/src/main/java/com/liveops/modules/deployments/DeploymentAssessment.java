package com.liveops.modules.deployments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deployment_assessments")
public class DeploymentAssessment {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(name = "github_connection_id")
    private UUID githubConnectionId;

    @Column(name = "policy_id")
    private UUID policyId;

    @Column(name = "event_source", nullable = false, length = 32)
    private String eventSource;

    @Column(name = "repo_full_name", length = 160)
    private String repoFullName;

    @Column(name = "pr_number")
    private Integer prNumber;

    @Column(name = "commit_sha", length = 120)
    private String commitSha;

    @Column(name = "release_tag", length = 120)
    private String releaseTag;

    @Column(name = "target_environment", nullable = false, length = 40)
    private String targetEnvironment;

    @Column(name = "changed_files_json", nullable = false, columnDefinition = "TEXT")
    private String changedFilesJson;

    @Column(name = "changed_components_json", nullable = false, columnDefinition = "TEXT")
    private String changedComponentsJson;

    @Column(name = "config_changes_json", nullable = false, columnDefinition = "TEXT")
    private String configChangesJson;

    @Column(name = "matched_incidents_json", nullable = false, columnDefinition = "TEXT")
    private String matchedIncidentsJson;

    @Column(name = "selected_scenario_ids_json", nullable = false, columnDefinition = "TEXT")
    private String selectedScenarioIdsJson;

    @Column(name = "experiment_results_json", nullable = false, columnDefinition = "TEXT")
    private String experimentResultsJson;

    @Column(name = "measured_metrics_json", nullable = false, columnDefinition = "TEXT")
    private String measuredMetricsJson;

    @Column(name = "experiments_actually_executed", nullable = false)
    private boolean experimentsActuallyExecuted;

    @Column(name = "risk_score", nullable = false)
    private double riskScore;

    @Column(name = "ml_risk_score")
    private Double mlRiskScore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private DeploymentDecision decision;

    @Column(name = "risk_factors_json", nullable = false, columnDefinition = "TEXT")
    private String riskFactorsJson;

    @Column(name = "policy_applied_json", nullable = false, columnDefinition = "TEXT")
    private String policyAppliedJson;

    @Column(name = "evidence_explanation", nullable = false, columnDefinition = "TEXT")
    private String evidenceExplanation;

    @Column(name = "missing_historical_data", nullable = false)
    private boolean missingHistoricalData;

    @Column(name = "github_permissions_complete", nullable = false)
    private boolean githubPermissionsComplete;

    @Column(name = "triggered_by_id")
    private UUID triggeredById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeploymentAssessment() {
    }

    public DeploymentAssessment(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            UUID githubConnectionId,
            UUID policyId,
            String eventSource,
            String repoFullName,
            Integer prNumber,
            String commitSha,
            String releaseTag,
            String targetEnvironment,
            String changedFilesJson,
            String changedComponentsJson,
            String configChangesJson,
            String matchedIncidentsJson,
            String selectedScenarioIdsJson,
            String experimentResultsJson,
            String measuredMetricsJson,
            boolean experimentsActuallyExecuted,
            double riskScore,
            Double mlRiskScore,
            DeploymentDecision decision,
            String riskFactorsJson,
            String policyAppliedJson,
            String evidenceExplanation,
            boolean missingHistoricalData,
            boolean githubPermissionsComplete,
            UUID triggeredById,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.githubConnectionId = githubConnectionId;
        this.policyId = policyId;
        this.eventSource = eventSource;
        this.repoFullName = repoFullName;
        this.prNumber = prNumber;
        this.commitSha = commitSha;
        this.releaseTag = releaseTag;
        this.targetEnvironment = targetEnvironment;
        this.changedFilesJson = changedFilesJson;
        this.changedComponentsJson = changedComponentsJson;
        this.configChangesJson = configChangesJson;
        this.matchedIncidentsJson = matchedIncidentsJson;
        this.selectedScenarioIdsJson = selectedScenarioIdsJson;
        this.experimentResultsJson = experimentResultsJson;
        this.measuredMetricsJson = measuredMetricsJson;
        this.experimentsActuallyExecuted = experimentsActuallyExecuted;
        this.riskScore = riskScore;
        this.mlRiskScore = mlRiskScore;
        this.decision = decision;
        this.riskFactorsJson = riskFactorsJson;
        this.policyAppliedJson = policyAppliedJson;
        this.evidenceExplanation = evidenceExplanation;
        this.missingHistoricalData = missingHistoricalData;
        this.githubPermissionsComplete = githubPermissionsComplete;
        this.triggeredById = triggeredById;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public UUID getGithubConnectionId() { return githubConnectionId; }
    public UUID getPolicyId() { return policyId; }
    public String getEventSource() { return eventSource; }
    public String getRepoFullName() { return repoFullName; }
    public Integer getPrNumber() { return prNumber; }
    public String getCommitSha() { return commitSha; }
    public String getReleaseTag() { return releaseTag; }
    public String getTargetEnvironment() { return targetEnvironment; }
    public String getChangedFilesJson() { return changedFilesJson; }
    public String getChangedComponentsJson() { return changedComponentsJson; }
    public String getConfigChangesJson() { return configChangesJson; }
    public String getMatchedIncidentsJson() { return matchedIncidentsJson; }
    public String getSelectedScenarioIdsJson() { return selectedScenarioIdsJson; }
    public String getExperimentResultsJson() { return experimentResultsJson; }
    public String getMeasuredMetricsJson() { return measuredMetricsJson; }
    public boolean isExperimentsActuallyExecuted() { return experimentsActuallyExecuted; }
    public double getRiskScore() { return riskScore; }
    public Double getMlRiskScore() { return mlRiskScore; }
    public DeploymentDecision getDecision() { return decision; }
    public String getRiskFactorsJson() { return riskFactorsJson; }
    public String getPolicyAppliedJson() { return policyAppliedJson; }
    public String getEvidenceExplanation() { return evidenceExplanation; }
    public boolean isMissingHistoricalData() { return missingHistoricalData; }
    public boolean isGithubPermissionsComplete() { return githubPermissionsComplete; }
    public UUID getTriggeredById() { return triggeredById; }
    public Instant getCreatedAt() { return createdAt; }
}
