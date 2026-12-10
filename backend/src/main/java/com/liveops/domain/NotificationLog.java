package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_logs")
public class NotificationLog {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Column(nullable = false, length = 32)
    private String channel;

    @Column(nullable = false, length = 500)
    private String target;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(length = 500)
    private String detail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected NotificationLog() {
    }

    public NotificationLog(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            String channel,
            String target,
            String status,
            String detail,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.incidentId = incidentId;
        this.channel = channel;
        this.target = target;
        this.status = status;
        this.detail = detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getIncidentId() { return incidentId; }
    public String getChannel() { return channel; }
    public String getTarget() { return target; }
    public String getStatus() { return status; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
