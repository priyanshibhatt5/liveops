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
    public Instant getCreatedAt() { return createdAt; }
}
