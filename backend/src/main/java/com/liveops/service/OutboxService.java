package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.DeadLetterEvent;
import com.liveops.domain.OutboxEvent;
import com.liveops.domain.OutboxStatus;
import com.liveops.repository.DeadLetterEventRepository;
import com.liveops.repository.OutboxEventRepository;
import com.liveops.web.dto.OperationsDtos.DeadLetterEventView;
import com.liveops.web.dto.OperationsDtos.OutboxEventView;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OutboxService {

    private static final int MAX_RETRIES = 5;

    private final OutboxEventRepository outboxRepository;
    private final DeadLetterEventRepository dlqRepository;
    private final OutboxPublisher outboxPublisher;
    private final AppProperties properties;
    private final Counter publishedCounter;
    private final Counter failedCounter;
    private final Counter dlqCounter;

    public OutboxService(
            OutboxEventRepository outboxRepository,
            DeadLetterEventRepository dlqRepository,
            OutboxPublisher outboxPublisher,
            AppProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.outboxRepository = outboxRepository;
        this.dlqRepository = dlqRepository;
        this.outboxPublisher = outboxPublisher;
        this.properties = properties;
        this.publishedCounter = Counter.builder("liveops.outbox.published")
                .description("Outbox events successfully relayed")
                .register(meterRegistry);
        this.failedCounter = Counter.builder("liveops.outbox.failed")
                .description("Outbox event relay failures")
                .register(meterRegistry);
        this.dlqCounter = Counter.builder("liveops.outbox.dead_letters")
                .description("Outbox events routed to dead-letter storage after retry exhaustion")
                .register(meterRegistry);
    }

    @Transactional
    public OutboxEvent enqueue(
            UUID tenantId,
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String topic,
            String summary
    ) {
        Instant now = Instant.now();
        UUID eventId = UUID.randomUUID();
        String payload = "{\"eventId\":\"" + eventId
                + "\",\"eventType\":\"" + escapeJson(eventType)
                + "\",\"tenantId\":\"" + tenantId
                + "\",\"aggregateType\":\"" + escapeJson(aggregateType)
                + "\",\"aggregateId\":\"" + aggregateId
                + "\",\"summary\":\"" + escapeJson(summary)
                + "\",\"timestamp\":\"" + now + "\"}";

        OutboxEvent event = new OutboxEvent(
                eventId,
                tenantId,
                aggregateType,
                aggregateId,
                eventType,
                topic,
                payload,
                now
        );
        return outboxRepository.save(event);
    }

    @Scheduled(fixedDelay = 3000)
    public void scheduledRelay() {
        if (!properties.outboxRelayEnabled()) {
            return;
        }
        relayPending();
    }

    @Transactional
    public int relayPending() {
        Instant now = Instant.now();
        List<OutboxEvent> pending = outboxRepository
                .findTop50ByStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(OutboxStatus.PENDING, now);
        return processOutboxBatch(pending, now);
    }

    @Transactional
    public int relayPendingForTenant(UUID tenantId) {
        Instant now = Instant.now();
        List<OutboxEvent> pending = outboxRepository
                .findTop50ByTenantIdAndStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(tenantId, OutboxStatus.PENDING, now);
        return processOutboxBatch(pending, now);
    }

    private int processOutboxBatch(List<OutboxEvent> pending, Instant now) {
        int publishedCount = 0;

        for (OutboxEvent event : pending) {
            try {
                outboxPublisher.publish(event);
                event.markPublished(now);
                publishedCounter.increment();
                publishedCount++;
            } catch (Exception ex) {
                event.markFailedAttempt(now, ex.getMessage(), MAX_RETRIES);
                failedCounter.increment();
                if (event.getStatus() == OutboxStatus.FAILED) {
                    routeToDeadLetter(event, ex.getMessage(), now);
                }
            }
            outboxRepository.save(event);
        }
        return publishedCount;
    }

    private void routeToDeadLetter(OutboxEvent event, String error, Instant now) {
        dlqRepository.save(new DeadLetterEvent(
                UUID.randomUUID(),
                event.getTenantId(),
                event.getId(),
                event.getTopic() + ".dlq",
                event.getAggregateId(),
                event.getEventType(),
                event.getPayload(),
                error,
                event.getRetryCount(),
                now
        ));
        dlqCounter.increment();
    }

    @Transactional(readOnly = true)
    public List<DeadLetterEventView> listDeadLetters(UUID tenantId) {
        return dlqRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(d -> new DeadLetterEventView(
                        d.getId(),
                        d.getOutboxEventId(),
                        d.getTopic(),
                        d.getAggregateId(),
                        d.getEventType(),
                        d.getFailureReason(),
                        d.getRetryCount(),
                        d.getReplayedAt(),
                        d.getCreatedAt()
                ))
                .toList();
    }

    @Transactional
    public DeadLetterEventView replayDeadLetter(UUID tenantId, UUID dlqId) {
        DeadLetterEvent dlq = dlqRepository.findByIdAndTenantId(dlqId, tenantId)
                .orElseThrow(() -> new NotFoundException("Dead-letter event not found"));
        Instant now = Instant.now();
        if (dlq.getOutboxEventId() != null) {
            outboxRepository.findById(dlq.getOutboxEventId()).ifPresent(ev -> {
                ev.resetForReplay(now);
                outboxRepository.save(ev);
            });
        } else {
            outboxRepository.save(new OutboxEvent(
                    UUID.randomUUID(),
                    tenantId,
                    "DEAD_LETTER_REPLAY",
                    dlq.getAggregateId() != null ? dlq.getAggregateId() : dlq.getId(),
                    dlq.getEventType(),
                    dlq.getTopic().replace(".dlq", ""),
                    dlq.getPayload(),
                    now
            ));
        }
        dlq.markReplayed(now);
        dlqRepository.save(dlq);
        return new DeadLetterEventView(
                dlq.getId(), dlq.getOutboxEventId(), dlq.getTopic(), dlq.getAggregateId(),
                dlq.getEventType(), dlq.getFailureReason(), dlq.getRetryCount(), dlq.getReplayedAt(), dlq.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<OutboxEventView> listRecent(UUID tenantId) {
        return outboxRepository.findTop50ByTenantIdOrderByCreatedAtDesc(tenantId)
                .stream()
                .map(e -> new OutboxEventView(
                        e.getId(),
                        e.getAggregateType(),
                        e.getAggregateId(),
                        e.getEventType(),
                        e.getTopic(),
                        e.getStatus(),
                        e.getRetryCount(),
                        e.getNextRetryAt(),
                        e.getPublishedAt(),
                        e.getLastError(),
                        e.getCreatedAt()
                ))
                .toList();
    }

    private String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "");
    }
}
