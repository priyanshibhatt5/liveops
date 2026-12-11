package com.liveops.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dead_letter_events")
public class DeadLetterEvent {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "outbox_event_id")
    private UUID outboxEventId;

    @Column(nullable = false, length = 120)
    private String topic;

    @Column(name = "aggregate_id")
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "replayed_at")
    private Instant replayedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DeadLetterEvent() {
    }

    public DeadLetterEvent(
            UUID id,
            UUID tenantId,
            UUID outboxEventId,
            String topic,
            UUID aggregateId,
            String eventType,
            String payload,
            String failureReason,
            int retryCount,
            Instant createdAt
    ) {
        this.id = id;
        this.tenantId = tenantId;
        this.outboxEventId = outboxEventId;
        this.topic = topic;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
        this.failureReason = failureReason != null && failureReason.length() > 500
                ? failureReason.substring(0, 500) : failureReason;
        this.retryCount = retryCount;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getOutboxEventId() { return outboxEventId; }
    public String getTopic() { return topic; }
    public UUID getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public String getFailureReason() { return failureReason; }
    public int getRetryCount() { return retryCount; }
    public Instant getReplayedAt() { return replayedAt; }
    public Instant getCreatedAt() { return createdAt; }

    public void markReplayed(Instant now) {
        this.replayedAt = now;
    }
}
