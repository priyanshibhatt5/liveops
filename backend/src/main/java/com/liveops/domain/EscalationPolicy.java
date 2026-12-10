package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "escalation_policies")
public class EscalationPolicy {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "ack_timeout_minutes", nullable = false)
    private int ackTimeoutMinutes;

    @Column(name = "resolve_sla_minutes", nullable = false)
    private int resolveSlaMinutes;

    @Column(name = "escalate_to_user_id")
    private UUID escalateToUserId;

    @Column(name = "webhook_url", length = 500)
    private String webhookUrl;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EscalationPolicy() {
    }

    public EscalationPolicy(
            UUID id,
            UUID tenantId,
            String name,
            int ackTimeoutMinutes,
            int resolveSlaMinutes,
            UUID escalateToUserId,
            String webhookUrl,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.ackTimeoutMinutes = ackTimeoutMinutes;
        this.resolveSlaMinutes = resolveSlaMinutes;
        this.escalateToUserId = escalateToUserId;
        this.webhookUrl = webhookUrl;
        this.enabled = true;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getName() { return name; }
    public int getAckTimeoutMinutes() { return ackTimeoutMinutes; }
    public int getResolveSlaMinutes() { return resolveSlaMinutes; }
    public UUID getEscalateToUserId() { return escalateToUserId; }
    public String getWebhookUrl() { return webhookUrl; }
    public boolean isEnabled() { return enabled; }
    public Instant getCreatedAt() { return createdAt; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
