package com.liveops.service;

import com.liveops.config.AppProperties;
import com.liveops.domain.OutboxEvent;
import com.liveops.domain.OutboxStatus;
import com.liveops.repository.OutboxEventRepository;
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
    private final OutboxPublisher outboxPublisher;
    private final AppProperties properties;
    private final Counter publishedCounter;
    private final Counter failedCounter;

    public OutboxService(
            OutboxEventRepository outboxRepository,
            OutboxPublisher outboxPublisher,
            AppProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.outboxRepository = outboxRepository;
        this.outboxPublisher = outboxPublisher;
        this.properties = properties;
        this.publishedCounter = Counter.builder("liveops.outbox.published")
                .description("Outbox events successfully relayed")
                .register(meterRegistry);
        this.failedCounter = Counter.builder("liveops.outbox.failed")
                .description("Outbox event relay failures")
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
        String payload = "{\"eventType\":\"" + escapeJson(eventType)
                + "\",\"tenantId\":\"" + tenantId
                + "\",\"aggregateType\":\"" + escapeJson(aggregateType)
                + "\",\"aggregateId\":\"" + aggregateId
                + "\",\"summary\":\"" + escapeJson(summary)
                + "\",\"timestamp\":\"" + now + "\"}";

        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(),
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
            }
            outboxRepository.save(event);
        }
        return publishedCount;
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
