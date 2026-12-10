package com.liveops.service;

import java.util.UUID;

public record OutboxPublishedApplicationEvent(
        UUID outboxId,
        UUID tenantId,
        String topic,
        String eventType,
        UUID aggregateId,
        String payload
) {
}
