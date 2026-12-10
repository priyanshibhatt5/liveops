package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_channels")
public class NotificationChannelEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "channel_type", nullable = false, length = 32)
    private String channelType;

    @Column(nullable = false, length = 500)
    private String target;

    @Enumerated(EnumType.STRING)
    @Column(name = "min_severity", nullable = false, length = 32)
    private IncidentSeverity minSeverity;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected NotificationChannelEntity() {
    }

    public NotificationChannelEntity(
            UUID id,
            UUID tenantId,
            String name,
            String channelType,
            String target,
            IncidentSeverity minSeverity,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.channelType = channelType;
        this.target = target;
        this.minSeverity = minSeverity;
        this.enabled = true;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getName() { return name; }
    public String getChannelType() { return channelType; }
    public String getTarget() { return target; }
    public IncidentSeverity getMinSeverity() { return minSeverity; }
    public boolean isEnabled() { return enabled; }
    public Instant getCreatedAt() { return createdAt; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
