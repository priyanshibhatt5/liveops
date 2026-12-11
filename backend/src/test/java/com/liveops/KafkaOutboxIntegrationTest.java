package com.liveops;

import com.liveops.domain.OutboxStatus;
import com.liveops.repository.OutboxEventRepository;
import com.liveops.service.KafkaIncidentConsumer;
import com.liveops.service.OutboxService;
import com.liveops.service.AuthService;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EmbeddedKafka(partitions = 1, topics = {"liveops.incidents"})
@TestPropertySource(properties = {
        "liveops.kafka-enabled=true",
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.datasource.url=jdbc:h2:mem:liveops_kafka_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class KafkaOutboxIntegrationTest {

    @Autowired private AuthService authService;
    @Autowired private OutboxService outboxService;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private KafkaIncidentConsumer consumer;

    @Test
    void outboxRelaysEventsToKafkaAndConsumerReceivesThem() throws Exception {
        AuthResponse auth = authService.register(new RegisterRequest(
                "KafkaOrg", "Kafka Admin", "kafka@org.io", "Password123!"
        ));

        outboxService.enqueue(
                auth.user().tenantId(),
                "INCIDENT",
                UUID.randomUUID(),
                "INCIDENT_CREATED",
                "liveops.incidents",
                "Kafka outbox verification"
        );

        int published = outboxService.relayPending();
        assertEquals(1, published);
        assertEquals(1, outboxRepository.countByTenantIdAndStatus(auth.user().tenantId(), OutboxStatus.PUBLISHED));

        long deadline = System.currentTimeMillis() + Duration.ofSeconds(10).toMillis();
        while (System.currentTimeMillis() < deadline && consumer.getReceivedPayloads().isEmpty()) {
            Thread.sleep(100);
        }

        assertFalse(consumer.getReceivedPayloads().isEmpty());
        assertTrue(consumer.getReceivedPayloads().getFirst().contains("Kafka outbox verification"));

        // Verify consumer duplicate message protection suppresses redelivered identical payload
        int before = consumer.getReceivedPayloads().size();
        consumer.onIncidentEvent(consumer.getReceivedPayloads().getFirst());
        assertEquals(before, consumer.getReceivedPayloads().size());
    }
}
