package com.liveops.web.dto;

import com.liveops.domain.OutboxStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OperationsDtos {
    private OperationsDtos() {}

    public record CreateEscalationPolicyRequest(
            @NotBlank @Size(max = 120) String name,
            @Min(1) @Max(1440) int ackTimeoutMinutes,
            @Min(1) @Max(10080) int resolveSlaMinutes,
            UUID escalateToUserId,
            @Size(max = 500) String webhookUrl
    ) {}

    public record EscalationPolicyView(
            UUID id,
            String name,
            int ackTimeoutMinutes,
            int resolveSlaMinutes,
            UUID escalateToUserId,
            String escalateToName,
            String webhookUrl,
            boolean enabled,
            Instant createdAt
    ) {}

    public record OutboxEventView(
            UUID id,
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String topic,
            OutboxStatus status,
            int retryCount,
            Instant nextRetryAt,
            Instant publishedAt,
            String lastError,
            Instant createdAt
    ) {}

    public record DeadLetterEventView(
            UUID id,
            UUID outboxEventId,
            String topic,
            UUID aggregateId,
            String eventType,
            String failureReason,
            int retryCount,
            Instant replayedAt,
            Instant createdAt
    ) {}

    public record NotificationLogView(
            UUID id,
            UUID incidentId,
            String channel,
            String target,
            String status,
            String detail,
            Instant createdAt
    ) {}

    public record CreateDependencyRequest(
            @NotNull UUID sourceServiceId,
            @NotNull UUID dependsOnServiceId
    ) {}

    public record ServiceDependencyView(
            UUID id,
            UUID sourceServiceId,
            String sourceServiceName,
            UUID dependsOnServiceId,
            String dependsOnServiceName,
            Instant createdAt
    ) {}

    public record ImpactedServiceView(
            UUID serviceId,
            String serviceName,
            String status
    ) {}

    public record AnalyticsView(
            long totalIncidents,
            long openIncidents,
            long acknowledgedIncidents,
            long resolvedIncidents,
            long slaBreachedIncidents,
            double slaCompliancePercent,
            double meanTimeToAckSeconds,
            double meanTimeToResolveSeconds,
            long totalAlertsIngested,
            long deduplicatedAlertsSaved,
            double healthCheckUptimePercent,
            long outboxPendingCount,
            long outboxPublishedCount,
            long outboxFailedCount
    ) {}

    public record OnlineResponderView(
            UUID userId,
            String fullName,
            String role,
            Instant lastSeenAt
    ) {}

    public record BlastRadiusView(
            UUID rootServiceId,
            String rootServiceName,
            List<ImpactedServiceView> impactedServices
    ) {}

    public record GitHubActivityView(
            UUID id,
            UUID serviceId,
            String eventType,
            String repoName,
            String actor,
            String title,
            String refOrSha,
            String url,
            Instant occurredAt
    ) {}

    public record CreateRunbookRequest(
            UUID serviceId,
            @NotBlank @Size(max = 160) String title,
            @NotBlank @Size(max = 8000) String markdownSteps,
            @Size(max = 80) String actionLabel,
            @Size(max = 500) String actionWebhookUrl
    ) {}

    public record RunbookView(
            UUID id,
            UUID serviceId,
            String serviceName,
            String title,
            String markdownSteps,
            String actionLabel,
            String actionWebhookUrl,
            Instant createdAt
    ) {}

    public record ExecuteRunbookRequest(UUID incidentId) {}

    public record CreateNotificationChannelRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 32) String channelType,
            @NotBlank @Size(max = 500) String target,
            @NotNull com.liveops.domain.IncidentSeverity minSeverity
    ) {}

    public record NotificationChannelView(
            UUID id,
            String name,
            String channelType,
            String target,
            com.liveops.domain.IncidentSeverity minSeverity,
            boolean enabled,
            Instant createdAt
    ) {}
}
