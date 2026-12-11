package com.liveops.web.dto;

import com.liveops.domain.ServiceHealthStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public final class ServiceDtos {
    private ServiceDtos() {}

    public record CreateServiceRequest(
            @NotBlank @Size(max = 120) String name,
            @NotBlank @Size(max = 500) String healthUrl,
            @Min(5) @Max(3600) Integer checkIntervalSeconds,
            @Min(1) @Max(20) Integer failureThreshold,
            @Size(max = 160) String githubRepo,
            @Size(max = 160) String githubWebhookSecret,
            UUID applicationId,
            @Size(max = 40) String tier,
            @Size(max = 64) String runtime,
            @Size(max = 64) String versionTag,
            @Size(max = 500) String prometheusScrapeUrl,
            Map<String, String> metadata
    ) {
        public CreateServiceRequest(
                String name,
                String healthUrl,
                Integer checkIntervalSeconds,
                Integer failureThreshold
        ) {
            this(name, healthUrl, checkIntervalSeconds, failureThreshold, null, null, null, null, null, null, null, null);
        }

        public CreateServiceRequest(
                String name,
                String healthUrl,
                Integer checkIntervalSeconds,
                Integer failureThreshold,
                String githubRepo,
                String githubWebhookSecret
        ) {
            this(name, healthUrl, checkIntervalSeconds, failureThreshold, githubRepo, githubWebhookSecret, null, null, null, null, null, null);
        }

        public CreateServiceRequest(
                String name,
                String healthUrl,
                Integer checkIntervalSeconds,
                Integer failureThreshold,
                String githubRepo,
                String githubWebhookSecret,
                UUID applicationId
        ) {
            this(name, healthUrl, checkIntervalSeconds, failureThreshold, githubRepo, githubWebhookSecret, applicationId, null, null, null, null, null);
        }
    }

    public record UpdateServiceRequest(
            @Size(max = 120) String name,
            @Size(max = 500) String healthUrl,
            @Min(5) @Max(3600) Integer checkIntervalSeconds,
            @Min(1) @Max(20) Integer failureThreshold,
            UUID applicationId,
            @Size(max = 160) String githubRepo,
            @Size(max = 160) String githubWebhookSecret,
            @Size(max = 40) String tier,
            @Size(max = 64) String runtime,
            @Size(max = 64) String versionTag,
            @Size(max = 500) String prometheusScrapeUrl,
            Map<String, String> metadata
    ) {}

    public record ToggleServiceRequest(boolean enabled) {}

    public record ServiceView(
            UUID id,
            UUID tenantId,
            String name,
            String serviceKey,
            String healthUrl,
            int checkIntervalSeconds,
            int failureThreshold,
            int consecutiveFailures,
            ServiceHealthStatus currentStatus,
            Instant lastCheckedAt,
            String lastError,
            boolean enabled,
            String githubRepo,
            UUID applicationId,
            String tier,
            String runtime,
            String versionTag,
            String prometheusScrapeUrl,
            String metadataJson,
            Instant createdAt
    ) {}

    public record HealthCheckLogView(
            UUID id,
            UUID serviceId,
            boolean healthy,
            Integer statusCode,
            long latencyMs,
            String message,
            Instant checkedAt
    ) {}
}
