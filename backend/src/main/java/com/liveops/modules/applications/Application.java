package com.liveops.modules.applications;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "applications")
public class Application {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 120)
    private String slug;

    @Column(nullable = false, length = 40)
    private String environment;

    @Column(name = "repo_url", length = 500)
    private String repoUrl;

    @Column(name = "owner_team_id")
    private UUID ownerTeamId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Application() {
    }

    public Application(
            UUID id,
            UUID tenantId,
            String name,
            String slug,
            String environment,
            String repoUrl,
            UUID ownerTeamId,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.slug = slug;
        this.environment = environment;
        this.repoUrl = repoUrl;
        this.ownerTeamId = ownerTeamId;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getEnvironment() { return environment; }
    public String getRepoUrl() { return repoUrl; }
    public UUID getOwnerTeamId() { return ownerTeamId; }
    public Instant getCreatedAt() { return createdAt; }
}
