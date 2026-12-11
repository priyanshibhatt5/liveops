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

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "group_key", length = 200)
    private String groupKey;

    @Column(name = "investigating_at")
    private Instant investigatingAt;

    @Column(name = "reopened_count", nullable = false)
    private int reopenedCount;

    @Column(name = "last_reopened_at")
    private Instant lastReopenedAt;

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
    public long getVersion() { return version; }
    public String getGroupKey() { return groupKey; }
    public Instant getInvestigatingAt() { return investigatingAt; }
    public int getReopenedCount() { return reopenedCount; }
    public Instant getLastReopenedAt() { return lastReopenedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setGroupKey(String groupKey) {
        this.groupKey = groupKey;
    }

    public boolean escalateSeverity(IncidentSeverity targetSeverity, Instant now) {
        if (targetSeverity == null) return false;
        if (severityRank(targetSeverity) > severityRank(this.severity)) {
            this.severity = targetSeverity;
            this.updatedAt = now;
            return true;
        }
        return false;
    }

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
        if (!this.status.canTransitionTo(IncidentStatus.ACKNOWLEDGED)) {
            throw new IllegalStateException("Invalid incident transition from " + this.status + " to ACKNOWLEDGED");
        }
        this.status = IncidentStatus.ACKNOWLEDGED;
        if (this.acknowledgedAt == null) {
            this.acknowledgedAt = now;
        }
        this.updatedAt = now;
    }

    public void startInvestigation(Instant now) {
        if (!this.status.canTransitionTo(IncidentStatus.INVESTIGATING)) {
            throw new IllegalStateException("Invalid incident transition from " + this.status + " to INVESTIGATING");
        }
        this.status = IncidentStatus.INVESTIGATING;
        if (this.acknowledgedAt == null) {
            this.acknowledgedAt = now;
        }
        if (this.investigatingAt == null) {
            this.investigatingAt = now;
        }
        this.updatedAt = now;
    }

    public void assignTo(UUID assigneeId, Instant now) {
        this.assignedToId = assigneeId;
        this.updatedAt = now;
    }

    public void resolve(Instant now) {
        if (!this.status.canTransitionTo(IncidentStatus.RESOLVED)) {
            throw new IllegalStateException("Invalid incident transition from " + this.status + " to RESOLVED");
        }
        this.status = IncidentStatus.RESOLVED;
        this.resolvedAt = now;
        this.updatedAt = now;
    }

    public void reopen(Instant now) {
        if (!this.status.canTransitionTo(IncidentStatus.OPEN)) {
            throw new IllegalStateException("Invalid incident transition from " + this.status + " to OPEN (reopen)");
        }
        this.status = IncidentStatus.OPEN;
        this.resolvedAt = null;
        this.reopenedCount += 1;
        this.lastReopenedAt = now;
        this.updatedAt = now;
    }

    private int severityRank(IncidentSeverity sev) {
        return switch (sev) {
            case CRITICAL -> 4;
            case HIGH -> 3;
            case MEDIUM -> 2;
            case LOW -> 1;
        };
    }
}
