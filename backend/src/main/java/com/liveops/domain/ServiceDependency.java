package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "service_dependencies")
public class ServiceDependency {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "source_service_id", nullable = false)
    private UUID sourceServiceId;

    @Column(name = "depends_on_service_id", nullable = false)
    private UUID dependsOnServiceId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ServiceDependency() {
    }

    public ServiceDependency(
            UUID id,
            UUID tenantId,
            UUID sourceServiceId,
            UUID dependsOnServiceId,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.sourceServiceId = sourceServiceId;
        this.dependsOnServiceId = dependsOnServiceId;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getSourceServiceId() { return sourceServiceId; }
    public UUID getDependsOnServiceId() { return dependsOnServiceId; }
    public Instant getCreatedAt() { return createdAt; }
}
