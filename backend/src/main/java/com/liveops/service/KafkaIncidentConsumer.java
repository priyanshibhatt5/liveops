package com.liveops.service;

import com.liveops.modules.applications.IngestionApiKeyService;
import com.liveops.modules.shared.ShortLivedStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
@ConditionalOnProperty(name = "liveops.kafka-enabled", havingValue = "true")
public class KafkaIncidentConsumer {

    private static final Logger log = LoggerFactory.getLogger(KafkaIncidentConsumer.class);
    private final List<String> receivedPayloads = new CopyOnWriteArrayList<>();
    private final List<String> deadLetterPayloads = new CopyOnWriteArrayList<>();
    private final ShortLivedStateStore stateStore;

    public KafkaIncidentConsumer(ShortLivedStateStore stateStore) {
        this.stateStore = stateStore;
    }

    @KafkaListener(topics = "liveops.incidents", groupId = "liveops-incident-processors")
    public void onIncidentEvent(String payload) {
        String dedupKey = "kafka:msg:" + IngestionApiKeyService.sha256Hex(payload != null ? payload : "");
        if (!stateStore.putIfAbsent(dedupKey, "1", Duration.ofHours(6))) {
            log.debug("Suppressed duplicate Kafka incident delivery: {}", dedupKey);
            return;
        }
        log.info("Consumed Kafka incident event: {}", payload);
        receivedPayloads.add(payload);
        if (receivedPayloads.size() > 200) {
            receivedPayloads.removeFirst();
        }
    }

    @KafkaListener(topics = "liveops.incidents.dlq", groupId = "liveops-incident-dlq-processors")
    public void onDeadLetterEvent(String payload) {
        log.warn("Observed Kafka DLQ incident message: {}", payload);
        deadLetterPayloads.add(payload);
        if (deadLetterPayloads.size() > 100) {
            deadLetterPayloads.removeFirst();
        }
    }

    public List<String> getReceivedPayloads() {
        return List.copyOf(receivedPayloads);
    }

    public List<String> getDeadLetterPayloads() {
        return List.copyOf(deadLetterPayloads);
    }
}
