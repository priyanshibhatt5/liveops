package com.liveops.modules.deployments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "github_webhook_deliveries")
public class GitHubWebhookDelivery {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(name = "delivery_id", nullable = false, length = 160)
    private String deliveryId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Column(name = "repo_full_name", nullable = false, length = 160)
    private String repoFullName;

    @Column(name = "signature_valid", nullable = false)
    private boolean signatureValid;

    @Column(name = "payload_summary", length = 500)
    private String payloadSummary;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected GitHubWebhookDelivery() {
    }

    public GitHubWebhookDelivery(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String deliveryId,
            String eventType,
            String repoFullName,
            boolean signatureValid,
            String payloadSummary,
            Instant receivedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.deliveryId = deliveryId;
        this.eventType = eventType;
        this.repoFullName = repoFullName;
        this.signatureValid = signatureValid;
        this.payloadSummary = payloadSummary;
        this.receivedAt = receivedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getDeliveryId() { return deliveryId; }
    public String getEventType() { return eventType; }
    public String getRepoFullName() { return repoFullName; }
    public boolean isSignatureValid() { return signatureValid; }
    public String getPayloadSummary() { return payloadSummary; }
    public Instant getReceivedAt() { return receivedAt; }
}
