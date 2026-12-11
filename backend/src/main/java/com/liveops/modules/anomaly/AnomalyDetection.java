package com.liveops.modules.anomaly;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "anomaly_detections")
public class AnomalyDetection {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(name = "metric_name", nullable = false, length = 120)
    private String metricName;

    @Column(name = "anomaly_score", nullable = false)
    private double anomalyScore;

    @Column(name = "is_anomaly", nullable = false)
    private boolean anomaly;

    @Column(nullable = false)
    private double confidence;

    @Column(name = "detector_type", nullable = false, length = 40)
    private String detectorType;

    @Column(name = "model_version", nullable = false, length = 40)
    private String modelVersion;

    @Column(name = "contributing_features_json", columnDefinition = "TEXT")
    private String contributingFeaturesJson;

    @Column(name = "fallback_used", nullable = false)
    private boolean fallbackUsed;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    protected AnomalyDetection() {
    }

    public AnomalyDetection(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double anomalyScore,
            boolean anomaly,
            double confidence,
            String detectorType,
            String modelVersion,
            String contributingFeaturesJson,
            boolean fallbackUsed,
            Instant detectedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.serviceId = serviceId;
        this.metricName = metricName;
        this.anomalyScore = anomalyScore;
        this.anomaly = anomaly;
        this.confidence = confidence;
        this.detectorType = detectorType;
        this.modelVersion = modelVersion;
        this.contributingFeaturesJson = contributingFeaturesJson;
        this.fallbackUsed = fallbackUsed;
        this.detectedAt = detectedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getServiceId() { return serviceId; }
    public String getMetricName() { return metricName; }
    public double getAnomalyScore() { return anomalyScore; }
    public boolean isAnomaly() { return anomaly; }
    public double getConfidence() { return confidence; }
    public String getDetectorType() { return detectorType; }
    public String getModelVersion() { return modelVersion; }
    public String getContributingFeaturesJson() { return contributingFeaturesJson; }
    public boolean isFallbackUsed() { return fallbackUsed; }
    public Instant getDetectedAt() { return detectedAt; }
}
