package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "monitored_services")
public class MonitoredService {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "service_key", nullable = false, unique = true, length = 120)
    private String serviceKey;

    @Column(name = "health_url", nullable = false, length = 500)
    private String healthUrl;

    @Column(name = "check_interval_seconds", nullable = false)
    private int checkIntervalSeconds;

    @Column(name = "failure_threshold", nullable = false)
    private int failureThreshold;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_status", nullable = false, length = 32)
    private ServiceHealthStatus currentStatus;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "github_repo", length = 160)
    private String githubRepo;

    @Column(name = "github_webhook_secret", length = 160)
    private String githubWebhookSecret;

    @Column(name = "application_id")
    private UUID applicationId;

    @Column(nullable = false, length = 40)
    private String tier = "STANDARD";

    @Column(length = 64)
    private String runtime;

    @Column(name = "version_tag", length = 64)
    private String versionTag;

    @Column(name = "prometheus_scrape_url", length = 500)
    private String prometheusScrapeUrl;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MonitoredService() {
    }

    public MonitoredService(
            UUID id,
            UUID tenantId,
            String name,
            String serviceKey,
            String healthUrl,
            int checkIntervalSeconds,
            int failureThreshold,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.serviceKey = serviceKey;
        this.healthUrl = healthUrl;
        this.checkIntervalSeconds = checkIntervalSeconds;
        this.failureThreshold = failureThreshold;
        this.consecutiveFailures = 0;
        this.currentStatus = ServiceHealthStatus.UNKNOWN;
        this.enabled = true;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getName() { return name; }
    public String getServiceKey() { return serviceKey; }
    public String getHealthUrl() { return healthUrl; }
    public int getCheckIntervalSeconds() { return checkIntervalSeconds; }
    public int getFailureThreshold() { return failureThreshold; }
    public int getConsecutiveFailures() { return consecutiveFailures; }
    public ServiceHealthStatus getCurrentStatus() { return currentStatus; }
    public Instant getLastCheckedAt() { return lastCheckedAt; }
    public String getLastError() { return lastError; }
    public boolean isEnabled() { return enabled; }
    public String getGithubRepo() { return githubRepo; }
    public String getGithubWebhookSecret() { return githubWebhookSecret; }
    public UUID getApplicationId() { return applicationId; }
    public String getTier() { return tier; }
    public String getRuntime() { return runtime; }
    public String getVersionTag() { return versionTag; }
    public String getPrometheusScrapeUrl() { return prometheusScrapeUrl; }
    public String getMetadataJson() { return metadataJson; }
    public Instant getCreatedAt() { return createdAt; }

    public void setName(String name) { this.name = name; }
    public void setHealthUrl(String healthUrl) { this.healthUrl = healthUrl; }
    public void setCheckIntervalSeconds(int checkIntervalSeconds) { this.checkIntervalSeconds = checkIntervalSeconds; }
    public void setFailureThreshold(int failureThreshold) { this.failureThreshold = failureThreshold; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public void setGithubRepo(String githubRepo) { this.githubRepo = githubRepo; }
    public void setGithubWebhookSecret(String githubWebhookSecret) { this.githubWebhookSecret = githubWebhookSecret; }
    public void setApplicationId(UUID applicationId) { this.applicationId = applicationId; }
    public void setTier(String tier) { this.tier = tier != null && !tier.isBlank() ? tier : "STANDARD"; }
    public void setRuntime(String runtime) { this.runtime = runtime; }
    public void setVersionTag(String versionTag) { this.versionTag = versionTag; }
    public void setPrometheusScrapeUrl(String prometheusScrapeUrl) { this.prometheusScrapeUrl = prometheusScrapeUrl; }
    public void setMetadataJson(String metadataJson) { this.metadataJson = metadataJson; }

    public void recordHealthy(Instant checkedAt) {
        this.consecutiveFailures = 0;
        this.currentStatus = ServiceHealthStatus.HEALTHY;
        this.lastCheckedAt = checkedAt;
        this.lastError = null;
    }

    public void recordFailure(Instant checkedAt, String error) {
        this.consecutiveFailures += 1;
        this.lastCheckedAt = checkedAt;
        this.lastError = error != null && error.length() > 500 ? error.substring(0, 500) : error;
        this.currentStatus = this.consecutiveFailures >= this.failureThreshold
                ? ServiceHealthStatus.DOWN
                : ServiceHealthStatus.DEGRADED;
    }
}
