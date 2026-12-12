package com.liveops.modules.deployments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "deployment_policies")
public class DeploymentPolicy {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "warn_risk_threshold", nullable = false)
    private double warnRiskThreshold;

    @Column(name = "block_risk_threshold", nullable = false)
    private double blockRiskThreshold;

    @Column(name = "require_regression_execution", nullable = false)
    private boolean requireRegressionExecution;

    @Column(name = "block_on_failed_experiment", nullable = false)
    private boolean blockOnFailedExperiment;

    @Column(name = "warn_on_missing_history", nullable = false)
    private boolean warnOnMissingHistory;

    @Column(name = "warn_on_incomplete_github_perms", nullable = false)
    private boolean warnOnIncompleteGithubPerms;

    @Column(name = "auto_execute_verified_scenarios", nullable = false)
    private boolean autoExecuteVerifiedScenarios;

    @Column(name = "max_experiments_per_release", nullable = false)
    private int maxExperimentsPerRelease;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "updated_by_id")
    private UUID updatedById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DeploymentPolicy() {
    }

    public DeploymentPolicy(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String name,
            double warnRiskThreshold,
            double blockRiskThreshold,
            boolean requireRegressionExecution,
            boolean blockOnFailedExperiment,
            boolean warnOnMissingHistory,
            boolean warnOnIncompleteGithubPerms,
            boolean autoExecuteVerifiedScenarios,
            int maxExperimentsPerRelease,
            boolean enabled,
            UUID updatedById,
            Instant now
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.name = name;
        this.warnRiskThreshold = warnRiskThreshold;
        this.blockRiskThreshold = blockRiskThreshold;
        this.requireRegressionExecution = requireRegressionExecution;
        this.blockOnFailedExperiment = blockOnFailedExperiment;
        this.warnOnMissingHistory = warnOnMissingHistory;
        this.warnOnIncompleteGithubPerms = warnOnIncompleteGithubPerms;
        this.autoExecuteVerifiedScenarios = autoExecuteVerifiedScenarios;
        this.maxExperimentsPerRelease = maxExperimentsPerRelease;
        this.enabled = enabled;
        this.updatedById = updatedById;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getName() { return name; }
    public double getWarnRiskThreshold() { return warnRiskThreshold; }
    public double getBlockRiskThreshold() { return blockRiskThreshold; }
    public boolean isRequireRegressionExecution() { return requireRegressionExecution; }
    public boolean isBlockOnFailedExperiment() { return blockOnFailedExperiment; }
    public boolean isWarnOnMissingHistory() { return warnOnMissingHistory; }
    public boolean isWarnOnIncompleteGithubPerms() { return warnOnIncompleteGithubPerms; }
    public boolean isAutoExecuteVerifiedScenarios() { return autoExecuteVerifiedScenarios; }
    public int getMaxExperimentsPerRelease() { return maxExperimentsPerRelease; }
    public boolean isEnabled() { return enabled; }
    public UUID getUpdatedById() { return updatedById; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void updatePolicy(
            String name,
            double warnRiskThreshold,
            double blockRiskThreshold,
            boolean requireRegressionExecution,
            boolean blockOnFailedExperiment,
            boolean warnOnMissingHistory,
            boolean warnOnIncompleteGithubPerms,
            boolean autoExecuteVerifiedScenarios,
            int maxExperimentsPerRelease,
            boolean enabled,
            UUID updatedById,
            Instant now
    ) {
        this.name = name;
        this.warnRiskThreshold = warnRiskThreshold;
        this.blockRiskThreshold = blockRiskThreshold;
        this.requireRegressionExecution = requireRegressionExecution;
        this.blockOnFailedExperiment = blockOnFailedExperiment;
        this.warnOnMissingHistory = warnOnMissingHistory;
        this.warnOnIncompleteGithubPerms = warnOnIncompleteGithubPerms;
        this.autoExecuteVerifiedScenarios = autoExecuteVerifiedScenarios;
        this.maxExperimentsPerRelease = maxExperimentsPerRelease;
        this.enabled = enabled;
        this.updatedById = updatedById;
        this.updatedAt = now;
    }
}
