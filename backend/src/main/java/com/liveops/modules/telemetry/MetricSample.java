package com.liveops.modules.telemetry;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "metric_samples")
public class MetricSample {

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

    @Column(name = "metric_value", nullable = false)
    private double metricValue;

    @Column(nullable = false, length = 32)
    private String unit;

    @Column(name = "labels_json", columnDefinition = "TEXT")
    private String labelsJson;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "ingested_at", nullable = false)
    private Instant ingestedAt;

    protected MetricSample() {
    }

    public MetricSample(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double metricValue,
            String unit,
            String labelsJson,
            Instant recordedAt,
            Instant ingestedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.serviceId = serviceId;
        this.metricName = metricName;
        this.metricValue = metricValue;
        this.unit = unit;
        this.labelsJson = labelsJson;
        this.recordedAt = recordedAt;
        this.ingestedAt = ingestedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getServiceId() { return serviceId; }
    public String getMetricName() { return metricName; }
    public double getMetricValue() { return metricValue; }
    public String getUnit() { return unit; }
    public String getLabelsJson() { return labelsJson; }
    public Instant getRecordedAt() { return recordedAt; }
    public Instant getIngestedAt() { return ingestedAt; }
}
