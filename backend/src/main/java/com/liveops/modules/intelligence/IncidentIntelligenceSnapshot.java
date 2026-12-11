package com.liveops.modules.intelligence;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_intelligence_snapshots")
public class IncidentIntelligenceSnapshot {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Column(name = "fingerprint_hash", nullable = false, length = 64)
    private String fingerprintHash;

    @Column(name = "normalized_signature", nullable = false, columnDefinition = "TEXT")
    private String normalizedSignature;

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion;

    @Column(name = "fallback_used", nullable = false)
    private boolean fallbackUsed;

    @Column(name = "insufficient_data", nullable = false)
    private boolean insufficientData;

    @Column(name = "recurrence_risk_score")
    private Double recurrenceRiskScore;

    @Column(name = "recurrence_risk_band", nullable = false, length = 32)
    private String recurrenceRiskBand;

    @Column(name = "summary_json", nullable = false, columnDefinition = "TEXT")
    private String summaryJson;

    @Column(name = "computed_at", nullable = false)
    private Instant computedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IncidentIntelligenceSnapshot() {
    }

    public IncidentIntelligenceSnapshot(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            String fingerprintHash,
            String normalizedSignature,
            String modelVersion,
            boolean fallbackUsed,
            boolean insufficientData,
            Double recurrenceRiskScore,
            String recurrenceRiskBand,
            String summaryJson,
            Instant computedAt,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.incidentId = incidentId;
        this.fingerprintHash = fingerprintHash;
        this.normalizedSignature = normalizedSignature;
        this.modelVersion = modelVersion;
        this.fallbackUsed = fallbackUsed;
        this.insufficientData = insufficientData;
        this.recurrenceRiskScore = recurrenceRiskScore;
        this.recurrenceRiskBand = recurrenceRiskBand;
        this.summaryJson = summaryJson;
        this.computedAt = computedAt;
        this.createdAt = createdAt;
    }

    public void update(
            String fingerprintHash,
            String normalizedSignature,
            String modelVersion,
            boolean fallbackUsed,
            boolean insufficientData,
            Double recurrenceRiskScore,
            String recurrenceRiskBand,
            String summaryJson,
            Instant computedAt
    ) {
        this.fingerprintHash = fingerprintHash;
        this.normalizedSignature = normalizedSignature;
        this.modelVersion = modelVersion;
        this.fallbackUsed = fallbackUsed;
        this.insufficientData = insufficientData;
        this.recurrenceRiskScore = recurrenceRiskScore;
        this.recurrenceRiskBand = recurrenceRiskBand;
        this.summaryJson = summaryJson;
        this.computedAt = computedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getIncidentId() { return incidentId; }
    public String getFingerprintHash() { return fingerprintHash; }
    public String getNormalizedSignature() { return normalizedSignature; }
    public String getModelVersion() { return modelVersion; }
    public boolean isFallbackUsed() { return fallbackUsed; }
    public boolean isInsufficientData() { return insufficientData; }
    public Double getRecurrenceRiskScore() { return recurrenceRiskScore; }
    public String getRecurrenceRiskBand() { return recurrenceRiskBand; }
    public String getSummaryJson() { return summaryJson; }
    public Instant getComputedAt() { return computedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
