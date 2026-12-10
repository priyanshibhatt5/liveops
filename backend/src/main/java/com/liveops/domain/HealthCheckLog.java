package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "health_check_logs")
public class HealthCheckLog {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(nullable = false)
    private boolean healthy;

    @Column(name = "status_code")
    private Integer statusCode;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(length = 500)
    private String message;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    protected HealthCheckLog() {
    }

    public HealthCheckLog(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            boolean healthy,
            Integer statusCode,
            long latencyMs,
            String message,
            Instant checkedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.healthy = healthy;
        this.statusCode = statusCode;
        this.latencyMs = latencyMs;
        this.message = message != null && message.length() > 500 ? message.substring(0, 500) : message;
        this.checkedAt = checkedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public boolean isHealthy() { return healthy; }
    public Integer getStatusCode() { return statusCode; }
    public long getLatencyMs() { return latencyMs; }
    public String getMessage() { return message; }
    public Instant getCheckedAt() { return checkedAt; }
}
