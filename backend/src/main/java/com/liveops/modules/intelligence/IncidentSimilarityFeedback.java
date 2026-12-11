package com.liveops.modules.intelligence;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_similarity_feedback")
public class IncidentSimilarityFeedback {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "incident_id", nullable = false)
    private UUID incidentId;

    @Column(name = "similar_incident_id", nullable = false)
    private UUID similarIncidentId;

    @Column(nullable = false)
    private boolean helpful;

    @Column(length = 500)
    private String note;

    @Column(name = "submitted_by_id")
    private UUID submittedById;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected IncidentSimilarityFeedback() {
    }

    public IncidentSimilarityFeedback(
            UUID id,
            UUID tenantId,
            UUID incidentId,
            UUID similarIncidentId,
            boolean helpful,
            String note,
            UUID submittedById,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.incidentId = incidentId;
        this.similarIncidentId = similarIncidentId;
        this.helpful = helpful;
        this.note = note;
        this.submittedById = submittedById;
        this.createdAt = createdAt;
    }

    public void updateFeedback(boolean helpful, String note, UUID submittedById) {
        this.helpful = helpful;
        this.note = note;
        this.submittedById = submittedById;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getIncidentId() { return incidentId; }
    public UUID getSimilarIncidentId() { return similarIncidentId; }
    public boolean isHelpful() { return helpful; }
    public String getNote() { return note; }
    public UUID getSubmittedById() { return submittedById; }
    public Instant getCreatedAt() { return createdAt; }
}
