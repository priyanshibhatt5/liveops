package com.liveops.modules.collaboration;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_shared_notes")
public class IncidentSharedNote {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "updated_by_id")
    private UUID updatedById;

    @Column(name = "updated_by_name", nullable = false, length = 120)
    private String updatedByName;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected IncidentSharedNote() {
    }

    public IncidentSharedNote(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            String content,
            UUID updatedById,
            String updatedByName,
            Instant updatedAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.incidentId = incidentId;
        this.content = content;
        this.updatedById = updatedById;
        this.updatedByName = updatedByName;
        this.updatedAt = updatedAt;
    }

    public void update(String content, UUID updatedById, String updatedByName, Instant updatedAt) {
        this.content = content;
        this.updatedById = updatedById;
        this.updatedByName = updatedByName;
        this.updatedAt = updatedAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getIncidentId() { return incidentId; }
    public String getContent() { return content; }
    public UUID getUpdatedById() { return updatedById; }
    public String getUpdatedByName() { return updatedByName; }
    public long getVersion() { return version; }
    public Instant getUpdatedAt() { return updatedAt; }
}
