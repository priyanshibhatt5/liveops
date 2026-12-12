package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "runbooks")
public class Runbook {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(name = "markdown_steps", nullable = false, columnDefinition = "TEXT")
    private String markdownSteps;

    @Column(name = "action_label", length = 80)
    private String actionLabel;

    @Column(name = "action_webhook_url", length = 500)
    private String actionWebhookUrl;

    @Column(name = "action_type", nullable = false, length = 48)
    private String actionType = "DIAGNOSTIC_HEALTH_CHECK";

    @Column(name = "input_schema_json", nullable = false, columnDefinition = "TEXT")
    private String inputSchemaJson = "{}";

    @Column(name = "default_parameters_json", nullable = false, columnDefinition = "TEXT")
    private String defaultParametersJson = "{}";

    @Column(name = "requires_approval", nullable = false)
    private boolean requiresApproval = true;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds = 30;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries = 1;

    @Column(name = "rollback_action_type", length = 48)
    private String rollbackActionType;

    @Column(name = "allow_production", nullable = false)
    private boolean allowProduction = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Runbook() {
    }

    public Runbook(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String title,
            String markdownSteps,
            String actionLabel,
            String actionWebhookUrl,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.title = title;
        this.markdownSteps = markdownSteps;
        this.actionLabel = actionLabel;
        this.actionWebhookUrl = actionWebhookUrl;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getTitle() { return title; }
    public String getMarkdownSteps() { return markdownSteps; }
    public String getActionLabel() { return actionLabel; }
    public String getActionWebhookUrl() { return actionWebhookUrl; }
    public String getActionType() { return actionType; }
    public String getInputSchemaJson() { return inputSchemaJson; }
    public String getDefaultParametersJson() { return defaultParametersJson; }
    public boolean isRequiresApproval() { return requiresApproval; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public int getMaxRetries() { return maxRetries; }
    public String getRollbackActionType() { return rollbackActionType; }
    public boolean isAllowProduction() { return allowProduction; }
    public Instant getCreatedAt() { return createdAt; }

    public void configureRemediation(
            String actionType,
            String inputSchemaJson,
            String defaultParametersJson,
            boolean requiresApproval,
            int timeoutSeconds,
            int maxRetries,
            String rollbackActionType,
            boolean allowProduction
    ) {
        this.actionType = actionType != null ? actionType : "DIAGNOSTIC_HEALTH_CHECK";
        this.inputSchemaJson = inputSchemaJson != null ? inputSchemaJson : "{}";
        this.defaultParametersJson = defaultParametersJson != null ? defaultParametersJson : "{}";
        this.requiresApproval = requiresApproval;
        this.timeoutSeconds = Math.max(5, Math.min(120, timeoutSeconds));
        this.maxRetries = Math.max(0, Math.min(3, maxRetries));
        this.rollbackActionType = rollbackActionType;
        this.allowProduction = allowProduction;
    }
}
