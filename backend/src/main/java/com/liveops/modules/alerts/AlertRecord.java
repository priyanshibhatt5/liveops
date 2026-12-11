package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "alert_records")
public class AlertRecord {

    public enum AlertRecordStatus {
        FIRING,
        RESOLVED
    }

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "application_id")
    private UUID applicationId;

    @Column(name = "service_id")
    private UUID serviceId;

    @Column(name = "incident_id")
    private UUID incidentId;

    @Column(name = "idempotency_key", nullable = false, length = 160)
    private String idempotencyKey;

    @Column(nullable = false, length = 200)
    private String fingerprint;

    @Column(name = "group_key", length = 200)
    private String groupKey;

    @Column(nullable = false, length = 40)
    private String source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private AlertRecordStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private IncidentSeverity severity;

    @Column(name = "alert_name", nullable = false, length = 160)
    private String alertName;

    @Column(length = 500)
    private String summary;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "labels_json", columnDefinition = "TEXT")
    private String labelsJson;

    @Column(name = "annotations_json", columnDefinition = "TEXT")
    private String annotationsJson;

    @Column(name = "generator_url", length = 500)
    private String generatorUrl;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at")
    private Instant endsAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AlertRecord() {
    }

    public AlertRecord(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            UUID incidentId,
            String idempotencyKey,
            String fingerprint,
            String source,
            AlertRecordStatus status,
            IncidentSeverity severity,
            String alertName,
            String summary,
            String description,
            String labelsJson,
            String annotationsJson,
            String generatorUrl,
            Instant startsAt,
            Instant endsAt,
            Instant receivedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.serviceId = serviceId;
        this.incidentId = incidentId;
        this.idempotencyKey = idempotencyKey;
        this.fingerprint = fingerprint;
        this.source = source;
        this.status = status;
        this.severity = severity;
        this.alertName = alertName;
        this.summary = summary;
        this.description = description;
        this.labelsJson = labelsJson;
        this.annotationsJson = annotationsJson;
        this.generatorUrl = generatorUrl;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.receivedAt = receivedAt;
        this.updatedAt = receivedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getServiceId() { return serviceId; }
    public UUID getIncidentId() { return incidentId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getFingerprint() { return fingerprint; }
    public String getGroupKey() { return groupKey; }
    public String getSource() { return source; }

    public void setGroupKey(String groupKey) {
        this.groupKey = groupKey;
    }
    public AlertRecordStatus getStatus() { return status; }
    public IncidentSeverity getSeverity() { return severity; }
    public String getAlertName() { return alertName; }
    public String getSummary() { return summary; }
    public String getDescription() { return description; }
    public String getLabelsJson() { return labelsJson; }
    public String getAnnotationsJson() { return annotationsJson; }
    public String getGeneratorUrl() { return generatorUrl; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void linkIncident(UUID incidentId, Instant now) {
        this.incidentId = incidentId;
        this.updatedAt = now;
    }
}
