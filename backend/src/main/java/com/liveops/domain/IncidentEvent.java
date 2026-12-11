package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_events")
public class IncidentEvent {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_name", nullable = false, length = 120)
    private String actorName;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40)
    private IncidentEventType eventType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(name = "client_message_id", length = 120)
    private String clientMessageId;

    @Column(name = "metadata_json", columnDefinition = "TEXT")
    private String metadataJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IncidentEvent() {
    }

    public IncidentEvent(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            UUID actorId,
            String actorName,
            IncidentEventType eventType,
            String message,
            Instant createdAt
    ) {
        this(id, tenantId, incidentId, actorId, actorName, eventType, message, null, null, createdAt);
    }

    public IncidentEvent(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            UUID actorId,
            String actorName,
            IncidentEventType eventType,
            String message,
            String clientMessageId,
            String metadataJson,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.incidentId = incidentId;
        this.actorId = actorId;
        this.actorName = actorName;
        this.eventType = eventType;
        this.message = message;
        this.clientMessageId = clientMessageId;
        this.metadataJson = metadataJson;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getIncidentId() { return incidentId; }
    public UUID getActorId() { return actorId; }
    public String getActorName() { return actorName; }
    public IncidentEventType getEventType() { return eventType; }
    public String getMessage() { return message; }
    public String getClientMessageId() { return clientMessageId; }
    public String getMetadataJson() { return metadataJson; }
    public Instant getCreatedAt() { return createdAt; }
}
