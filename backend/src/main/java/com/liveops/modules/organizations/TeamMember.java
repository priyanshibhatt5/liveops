package com.liveops.modules.organizations;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "team_members")
public class TeamMember {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "team_id", nullable = false)
    private UUID teamId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "team_role", nullable = false, length = 32)
    private String teamRole;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TeamMember() {
    }

    public TeamMember(UUID id, UUID tenantId, UUID teamId, UUID userId, String teamRole, Instant createdAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.teamId = teamId;
        this.userId = userId;
        this.teamRole = teamRole;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getTeamId() { return teamId; }
    public UUID getUserId() { return userId; }
    public String getTeamRole() { return teamRole; }
    public Instant getCreatedAt() { return createdAt; }
}
