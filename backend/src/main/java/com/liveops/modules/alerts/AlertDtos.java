package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AlertDtos {

    private AlertDtos() {
    }

    public record IngestAlertRequest(
            UUID tenantId,
            UUID applicationId,
            @NotNull UUID serviceId,
            @Size(max = 160) String idempotencyKey,
            @NotBlank @Size(max = 160) String alertName,
            @Size(max = 200) String fingerprint,
            @Size(max = 200) String groupKey,
            String status,
            IncidentSeverity severity,
            @Size(max = 500) String summary,
            @Size(max = 4000) String description,
            Map<String, String> labels,
            Map<String, String> annotations,
            @Size(max = 500) String generatorUrl,
            Instant startsAt,
            Instant endsAt
    ) {
        public IngestAlertRequest(
                UUID tenantId,
                UUID applicationId,
                UUID serviceId,
                String idempotencyKey,
                String alertName,
                String fingerprint,
                String status,
                IncidentSeverity severity,
                String summary,
                String description,
                Map<String, String> labels,
                Map<String, String> annotations,
                String generatorUrl,
                Instant startsAt,
                Instant endsAt
        ) {
            this(tenantId, applicationId, serviceId, idempotencyKey, alertName, fingerprint, null,
                    status, severity, summary, description, labels, annotations, generatorUrl, startsAt, endsAt);
        }
    }

    public record AlertmanagerWebhookRequest(
            String receiver,
            @NotBlank String status,
            @NotEmpty List<AlertmanagerAlert> alerts,
            Map<String, String> groupLabels,
            Map<String, String> commonLabels,
            Map<String, String> commonAnnotations,
            String externalURL,
            String version,
            String groupKey,
            Integer truncatedAlerts
    ) {}

    public record AlertmanagerAlert(
            String status,
            Map<String, String> labels,
            Map<String, String> annotations,
            String startsAt,
            String endsAt,
            String generatorURL,
            String fingerprint
    ) {}

    public record AlertRecordView(
            UUID id,
            UUID tenantId,
            UUID applicationId,
            UUID serviceId,
            UUID incidentId,
            String idempotencyKey,
            String fingerprint,
            String groupKey,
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
            Instant receivedAt,
            boolean duplicate
    ) {}

    public record AlertmanagerIngestResponse(
            int totalAlerts,
            int processedAlerts,
            int duplicateAlerts,
            int resolvedAlerts,
            String correlationId,
            List<AlertRecordView> alerts
    ) {}
}
