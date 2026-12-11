package com.liveops.modules.telemetry;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "service_logs")
public class ServiceLog {

    public enum LogLevel {
        TRACE,
        DEBUG,
        INFO,
        WARN,
        ERROR,
        FATAL
    }

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private LogLevel level;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(name = "trace_id", length = 128)
    private String traceId;

    @Column(name = "span_id", length = 64)
    private String spanId;

    @Column(name = "attributes_json", columnDefinition = "TEXT")
    private String attributesJson;

    @Column(name = "logged_at", nullable = false)
    private Instant loggedAt;

    @Column(name = "ingested_at", nullable = false)
    private Instant ingestedAt;

    protected ServiceLog() {
    }

    public ServiceLog(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            LogLevel level,
            String message,
            String traceId,
            String spanId,
            String attributesJson,
            Instant loggedAt,
            Instant ingestedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.serviceId = serviceId;
        this.level = level;
        this.message = message;
        this.traceId = traceId;
        this.spanId = spanId;
        this.attributesJson = attributesJson;
        this.loggedAt = loggedAt;
        this.ingestedAt = ingestedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getServiceId() { return serviceId; }
    public LogLevel getLevel() { return level; }
    public String getMessage() { return message; }
    public String getTraceId() { return traceId; }
    public String getSpanId() { return spanId; }
    public String getAttributesJson() { return attributesJson; }
    public Instant getLoggedAt() { return loggedAt; }
    public Instant getIngestedAt() { return ingestedAt; }
}
