package com.liveops.web.dto;

import com.liveops.domain.IncidentEventType;
import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentSource;
import com.liveops.domain.IncidentStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class IncidentDtos {
    private IncidentDtos() {}

    public record CreateIncidentRequest(
            UUID serviceId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 4000) String description,
            @NotNull IncidentSeverity severity,
            @Size(max = 200) String fingerprint
    ) {}

    public record AssignIncidentRequest(@NotNull UUID assigneeId) {}

    public record ChatMessageRequest(@NotBlank @Size(max = 2000) String message) {}

    public record WebhookAlertRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 4000) String description,
            IncidentSeverity severity,
            @Size(max = 200) String fingerprint
    ) {}

    public record IncidentView(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String serviceName,
            String title,
            String description,
            IncidentSeverity severity,
            IncidentStatus status,
            IncidentSource source,
            String fingerprint,
            UUID assignedToId,
            String assignedToName,
            UUID createdById,
            int alertCount,
            Instant acknowledgedAt,
            Instant resolvedAt,
            Instant ackDueAt,
            Instant resolveDueAt,
            boolean escalated,
            boolean slaBreached,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record IncidentEventView(
            UUID id,
            UUID incidentId,
            UUID actorId,
            String actorName,
            IncidentEventType eventType,
            String message,
            Instant createdAt
    ) {}

    public record RealtimeIncidentMessage(
            String action,
            IncidentView incident,
            IncidentEventView latestEvent
    ) {}
}
