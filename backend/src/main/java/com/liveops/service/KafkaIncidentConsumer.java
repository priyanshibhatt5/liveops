package com.liveops.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
@ConditionalOnProperty(name = "liveops.kafka-enabled", havingValue = "true")
public class KafkaIncidentConsumer {

    private static final Logger log = LoggerFactory.getLogger(KafkaIncidentConsumer.class);
    private final List<String> receivedPayloads = new CopyOnWriteArrayList<>();

    @KafkaListener(topics = "liveops.incidents", groupId = "liveops-incident-processors")
    public void onIncidentEvent(String payload) {
        log.info("Consumed Kafka incident event: {}", payload);
        receivedPayloads.add(payload);
        if (receivedPayloads.size() > 200) {
            receivedPayloads.removeFirst();
        }
    }

    public List<String> getReceivedPayloads() {
        return List.copyOf(receivedPayloads);
    }
}
