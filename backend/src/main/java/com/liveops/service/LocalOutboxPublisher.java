package com.liveops.service;

import com.liveops.domain.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "liveops.kafka-enabled", havingValue = "false", matchIfMissing = true)
public class LocalOutboxPublisher implements OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(LocalOutboxPublisher.class);
    private final ApplicationEventPublisher eventPublisher;

    public LocalOutboxPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Override
    public void publish(OutboxEvent event) {
        log.debug("Local outbox dispatch topic={} type={} aggregateId={}",
                event.getTopic(), event.getEventType(), event.getAggregateId());
        eventPublisher.publishEvent(new OutboxPublishedApplicationEvent(
                event.getId(),
                event.getTenantId(),
                event.getTopic(),
                event.getEventType(),
                event.getAggregateId(),
                event.getPayload()
        ));
    }
}
