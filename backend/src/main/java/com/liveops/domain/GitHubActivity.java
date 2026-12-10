package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "github_activities")
public class GitHubActivity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "service_id", nullable = false)
    private UUID serviceId;

    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    @Column(name = "repo_name", nullable = false, length = 160)
    private String repoName;

    @Column(nullable = false, length = 120)
    private String actor;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(name = "ref_or_sha", length = 120)
    private String refOrSha;

    @Column(length = 500)
    private String url;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected GitHubActivity() {
    }

    public GitHubActivity(
            UUID id,
            UUID tenantId,
            UUID serviceId,
            String eventType,
            String repoName,
            String actor,
            String title,
            String refOrSha,
            String url,
            Instant occurredAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.serviceId = serviceId;
        this.eventType = eventType;
        this.repoName = repoName;
        this.actor = actor;
        this.title = title != null && title.length() > 255 ? title.substring(0, 255) : title;
        this.refOrSha = refOrSha;
        this.url = url;
        this.occurredAt = occurredAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getServiceId() { return serviceId; }
    public String getEventType() { return eventType; }
    public String getRepoName() { return repoName; }
    public String getActor() { return actor; }
    public String getTitle() { return title; }
    public String getRefOrSha() { return refOrSha; }
    public String getUrl() { return url; }
    public Instant getOccurredAt() { return occurredAt; }
}
