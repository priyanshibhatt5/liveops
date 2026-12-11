package com.liveops.modules.telemetry;

import com.liveops.modules.telemetry.ServiceLog.LogLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TelemetryDtos {

    private TelemetryDtos() {
    }

    public record IngestMetricRequest(
            UUID tenantId,
            UUID applicationId,
            @NotNull UUID serviceId,
            @NotBlank @Size(max = 120) String metricName,
            @NotNull Double value,
            @NotBlank @Size(max = 32) String unit,
            Map<String, String> labels,
            Instant recordedAt
    ) {
        public IngestMetricRequest(
                UUID serviceId,
                String metricName,
                Double value,
                String unit,
                Map<String, String> labels,
                Instant recordedAt
        ) {
            this(null, null, serviceId, metricName, value, unit, labels, recordedAt);
        }
    }

    public record BatchMetricRequest(
            @NotEmpty List<IngestMetricRequest> items
    ) {}

    public record MetricSampleView(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            String metricName,
            double value,
            String unit,
            String labelsJson,
            Instant recordedAt,
            Instant ingestedAt
    ) {}

    public record IngestLogRequest(
            UUID tenantId,
            UUID applicationId,
            @NotNull UUID serviceId,
            @NotBlank @Size(max = 16) String level,
            @NotBlank @Size(max = 16000) String message,
            @Size(max = 128) String traceId,
            @Size(max = 64) String spanId,
            Map<String, Object> attributes,
            Instant loggedAt
    ) {
        public IngestLogRequest(
                UUID serviceId,
                String level,
                String message,
                String traceId,
                String spanId,
                Map<String, Object> attributes,
                Instant loggedAt
        ) {
            this(null, null, serviceId, level, message, traceId, spanId, attributes, loggedAt);
        }
    }

    public record BatchLogRequest(
            @NotEmpty List<IngestLogRequest> items
    ) {}

    public record ServiceLogView(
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
    ) {}

    public record BatchItemError(
            int index,
            String message
    ) {}

    public record BatchIngestionResult(
            int receivedCount,
            int acceptedCount,
            int rejectedCount,
            List<UUID> acceptedIds,
            List<BatchItemError> errors,
            String correlationId
    ) {}
}
