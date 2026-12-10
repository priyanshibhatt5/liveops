package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incidents")
public class Incident {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentSource source;

    @Column(length = 200)
    private String fingerprint;

    @Column(name = "assigned_to_id")
    private UUID assignedToId;

    @Column(name = "created_by_id")
    private UUID createdById;

    @Column(name = "alert_count", nullable = false)
    private int alertCount;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "ack_due_at")
    private Instant ackDueAt;

    @Column(name = "resolve_due_at")
    private Instant resolveDueAt;

    @Column(nullable = false)
    private boolean escalated;

    @Column(name = "escalated_at")
    private Instant escalatedAt;

    @Column(name = "sla_breached", nullable = false)
    private boolean slaBreached;

    @Column(name = "sla_breached_at")
    private Instant slaBreachedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Incident() {
    }

    public Incident(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentSource source,
            String fingerprint,
            UUID createdById,
            Instant now
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.title = title;
        this.description = description;
        this.severity = severity;
        this.status = IncidentStatus.OPEN;
        this.source = source;
        this.fingerprint = fingerprint;
        this.createdById = createdById;
        this.alertCount = 1;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public IncidentSeverity getSeverity() { return severity; }
    public IncidentStatus getStatus() { return status; }
    public IncidentSource getSource() { return source; }
    public String getFingerprint() { return fingerprint; }
    public UUID getAssignedToId() { return assignedToId; }
    public UUID getCreatedById() { return createdById; }
    public int getAlertCount() { return alertCount; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public Instant getAckDueAt() { return ackDueAt; }
    public Instant getResolveDueAt() { return resolveDueAt; }
    public boolean isEscalated() { return escalated; }
    public Instant getEscalatedAt() { return escalatedAt; }
    public boolean isSlaBreached() { return slaBreached; }
    public Instant getSlaBreachedAt() { return slaBreachedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setSlaDeadlines(Instant ackDueAt, Instant resolveDueAt) {
        this.ackDueAt = ackDueAt;
        this.resolveDueAt = resolveDueAt;
    }

    public void markEscalated(Instant now) {
        this.escalated = true;
        this.escalatedAt = now;
        this.updatedAt = now;
    }

    public void markSlaBreached(Instant now) {
        this.slaBreached = true;
        this.slaBreachedAt = now;
        this.updatedAt = now;
    }

    public void incrementAlertCount(Instant now) {
        this.alertCount += 1;
        this.updatedAt = now;
    }

    public void acknowledge(Instant now) {
        if (this.status == IncidentStatus.RESOLVED) {
            throw new IllegalStateException("Cannot acknowledge a resolved incident");
        }
        this.status = IncidentStatus.ACKNOWLEDGED;
        if (this.acknowledgedAt == null) {
            this.acknowledgedAt = now;
        }
        this.updatedAt = now;
    }

    public void assignTo(UUID assigneeId, Instant now) {
        this.assignedToId = assigneeId;
        this.updatedAt = now;
    }

    public void resolve(Instant now) {
        this.status = IncidentStatus.RESOLVED;
        this.resolvedAt = now;
        this.updatedAt = now;
    }
}
