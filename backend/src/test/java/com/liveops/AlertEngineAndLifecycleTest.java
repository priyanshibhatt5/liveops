package com.liveops;

import com.liveops.domain.*;
import com.liveops.modules.alerts.AlertDtos.*;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreatedApiKeyView;
import com.liveops.modules.audit.AuditLogRepository;
import com.liveops.modules.telemetry.TelemetryDtos.BatchMetricRequest;
import com.liveops.modules.telemetry.TelemetryDtos.IngestMetricRequest;
import com.liveops.repository.DeadLetterEventRepository;
import com.liveops.repository.IncidentRepository;
import com.liveops.repository.OutboxEventRepository;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.OperationsDtos.CreateDependencyRequest;
import com.liveops.web.dto.OperationsDtos.DeadLetterEventView;
import com.liveops.web.dto.ServiceDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "liveops.alerts.correlation-window-minutes=15",
        "spring.datasource.url=jdbc:h2:mem:liveops_subprompt4_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class AlertEngineAndLifecycleTest {

    @LocalServerPort
    private int port;

    @Autowired private IncidentRepository incidentRepository;
    @Autowired private DeadLetterEventRepository dlqRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void groupingSeverityStateMachineConcurrencyDlqAndIsolationWorkEndToEnd() throws Exception {
        RestClient http = client();

        AuthResponse orgA = http.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("AlertOps Alpha", "Alice Owner", "sub4a@org.io", "Password123!"))
                .retrieve().body(AuthResponse.class);
        AuthResponse orgB = http.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("AlertOps Beta", "Bob Owner", "sub4b@org.io", "Password123!"))
                .retrieve().body(AuthResponse.class);
        assertNotNull(orgA);
        assertNotNull(orgB);

        ApplicationView app = http.post().uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow", "staging", null, null))
                .retrieve().body(ApplicationView.class);
        assertNotNull(app);

        CreatedApiKeyView keyA = http.post().uri("/api/v1/applications/" + app.id() + "/api-keys")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApiKeyRequest("Alert Engine Key"))
                .retrieve().body(CreatedApiKeyView.class);
        assertNotNull(keyA);

        // Create 3-tier dependency DAG: order -> payment -> database (blast radius >= 2 on database)
        ServiceView dbSvc = createService(http, orgA.token(), "database", app.id(), "CRITICAL_PATH");
        ServiceView paySvc = createService(http, orgA.token(), "payment-service", app.id(), "CRITICAL_PATH");
        ServiceView ordSvc = createService(http, orgA.token(), "order-service", app.id(), "STANDARD");
        linkDep(http, orgA.token(), ordSvc.id(), paySvc.id());
        linkDep(http, orgA.token(), paySvc.id(), dbSvc.id());

        // 1. Alert Grouping inside Correlation Window + Dynamic Severity Calculation
        // Send LOW alert on CRITICAL_PATH dbSvc (blast radius = 2 -> dynamically raised to HIGH)
        AlertRecordView g1 = http.post().uri("/api/v1/telemetry/alerts")
                .header("X-LiveOps-Key", keyA.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestAlertRequest(
                        null, null, dbSvc.id(), "grp-idem-1", "HighQueryLatency", "fp-query-lat", "db-saturation-group",
                        "FIRING", IncidentSeverity.LOW, "DB query latency elevated", null, null, null, null, Instant.now(), null
                ))
                .retrieve().body(AlertRecordView.class);
        assertNotNull(g1);
        assertNotNull(g1.incidentId());

        // Different alert fingerprint in same (serviceId, groupKey) within correlation window merges into SAME incident
        AlertRecordView g2 = http.post().uri("/api/v1/telemetry/alerts")
                .header("X-LiveOps-Key", keyA.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestAlertRequest(
                        null, null, dbSvc.id(), "grp-idem-2", "PoolExhausted", "fp-pool-ex", "db-saturation-group",
                        "FIRING", IncidentSeverity.MEDIUM, "Pool 100%", null, null, null, null, Instant.now(), null
                ))
                .retrieve().body(AlertRecordView.class);
        assertNotNull(g2);
        assertEquals(g1.incidentId(), g2.incidentId());

        IncidentView groupedInc = http.get().uri("/api/incidents/" + g1.incidentId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(IncidentView.class);
        assertNotNull(groupedInc);
        assertEquals(2, groupedInc.alertCount());
        assertEquals(IncidentSeverity.HIGH, groupedInc.severity());

        // Check /api/incidents/{id}/alerts & /api/v1/alerts/{alertId}
        List<AlertRecordView> linkedAlerts = http.get().uri("/api/incidents/" + g1.incidentId() + "/alerts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(new ParameterizedTypeReference<>() {});
        assertNotNull(linkedAlerts);
        assertEquals(2, linkedAlerts.size());

        AlertRecordView singleAlert = http.get().uri("/api/v1/alerts/" + g1.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(AlertRecordView.class);
        assertNotNull(singleAlert);
        assertEquals("db-saturation-group", singleAlert.groupKey());

        // 2. Simultaneous Alert Ingestion Concurrency Test (6 parallel threads with shared fingerprint -> strictly 1 incident!)
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<AlertRecordView>> tasks = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                final int idx = t;
                tasks.add(() -> client().post().uri("/api/v1/telemetry/alerts")
                        .header("X-LiveOps-Key", keyA.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestAlertRequest(
                                null, null, paySvc.id(), "concurrent-" + idx, "ConcurrentStorm", "fp-concurrent-storm",
                                "concurrent-group", "FIRING", IncidentSeverity.HIGH, "Retry storm #" + idx,
                                null, null, null, null, Instant.now(), null
                        ))
                        .retrieve().body(AlertRecordView.class));
            }
            List<Future<AlertRecordView>> futures = pool.invokeAll(tasks);
            Set<UUID> incidentIds = new HashSet<>();
            for (Future<AlertRecordView> f : futures) {
                incidentIds.add(f.get(10, TimeUnit.SECONDS).incidentId());
            }
            assertEquals(1, incidentIds.size(), "Simultaneous correlated alerts must converge into 1 incident");
            IncidentView stormIncident = http.get().uri("/api/incidents/" + incidentIds.iterator().next())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                    .retrieve().body(IncidentView.class);
            assertNotNull(stormIncident);
            assertEquals(6, stormIncident.alertCount());
        } finally {
            pool.shutdownNow();
        }

        // 3. Anomaly Detection Event triggers Automatic Incident & AlertRecord
        List<IngestMetricRequest> normalPoints = java.util.stream.IntStream.range(0, 11)
                .mapToObj(i -> new IngestMetricRequest(
                        ordSvc.id(), "order.checkout.latency", 24.0 + (i % 2), "ms", Map.of(), Instant.now().minusSeconds(40L - i)))
                .toList();
        http.post().uri("/api/v1/telemetry/metrics/batch")
                .header("X-LiveOps-Key", keyA.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BatchMetricRequest(normalPoints))
                .retrieve().toBodilessEntity();
        http.post().uri("/api/v1/telemetry/metrics")
                .header("X-LiveOps-Key", keyA.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestMetricRequest(ordSvc.id(), "order.checkout.latency", 1900.0, "ms", Map.of(), Instant.now()))
                .retrieve().toBodilessEntity();

        List<IncidentView> anomalyIncidents = http.get()
                .uri("/api/incidents?serviceId=" + ordSvc.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(new ParameterizedTypeReference<>() {});
        assertNotNull(anomalyIncidents);
        assertEquals(1, anomalyIncidents.size());
        assertEquals(IncidentSource.ANOMALY_DETECTION, anomalyIncidents.getFirst().source());

        // 4. Incident State Machine Transitions & Invalid Transition Enforcement
        UUID incId = groupedInc.id();

        // Invalid: reopen OPEN incident -> 400
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/incidents/" + incId + "/reopen")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                        .retrieve().toBodilessEntity()).getStatusCode());

        // Valid: OPEN -> ACKNOWLEDGED
        IncidentView acked = http.post().uri("/api/incidents/" + incId + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(IncidentView.class);
        assertNotNull(acked);
        assertEquals(IncidentStatus.ACKNOWLEDGED, acked.status());

        // Invalid: ACKNOWLEDGED -> ACKNOWLEDGED -> 400
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/incidents/" + incId + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                        .retrieve().toBodilessEntity()).getStatusCode());

        // Valid: ACKNOWLEDGED -> INVESTIGATING + Note
        IncidentView investigating = http.post().uri("/api/incidents/" + incId + "/investigate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new InvestigateIncidentRequest("Inspecting HikariCP active connections"))
                .retrieve().body(IncidentView.class);
        assertNotNull(investigating);
        assertEquals(IncidentStatus.INVESTIGATING, investigating.status());
        assertNotNull(investigating.investigatingAt());

        http.post().uri("/api/incidents/" + incId + "/notes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new InvestigationNoteRequest("Found unclosed connection inside payment timeout path"))
                .retrieve().toBodilessEntity();

        // Valid: INVESTIGATING -> RESOLVED
        IncidentView resolved = http.post().uri("/api/incidents/" + incId + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ResolveIncidentRequest("Pool limit tuned and connection timeout lowered"))
                .retrieve().body(IncidentView.class);
        assertNotNull(resolved);
        assertEquals(IncidentStatus.RESOLVED, resolved.status());
        assertNotNull(resolved.resolvedAt());

        // Invalid transitions from RESOLVED: resolve again, investigate -> 400
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/incidents/" + incId + "/resolve")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                        .retrieve().toBodilessEntity()).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/incidents/" + incId + "/investigate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                        .retrieve().toBodilessEntity()).getStatusCode());

        // Valid: RESOLVED -> OPEN via Reopen
        IncidentView reopened = http.post().uri("/api/incidents/" + incId + "/reopen")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ReopenIncidentRequest("Error rate climbed again post-deploy"))
                .retrieve().body(IncidentView.class);
        assertNotNull(reopened);
        assertEquals(IncidentStatus.OPEN, reopened.status());
        assertEquals(1, reopened.reopenedCount());
        assertNull(reopened.resolvedAt());
        assertFalse(auditLogRepository.findByTenantIdAndActionOrderByCreatedAtDesc(
                orgA.user().tenantId(), "INCIDENT_REOPENED", PageRequest.of(0, 5)).isEmpty());

        // 5. Dead-Letter Queue Replay Flow & Tenant Isolation
        DeadLetterEvent dlq = dlqRepository.save(new DeadLetterEvent(
                UUID.randomUUID(),
                orgA.user().tenantId(),
                null,
                "liveops.incidents.dlq",
                incId,
                "INCIDENT_CREATED",
                "{\"eventType\":\"INCIDENT_CREATED\"}",
                "Simulated broker outage after 5 retries",
                5,
                Instant.now()
        ));

        List<DeadLetterEventView> dlqList = http.get().uri("/api/outbox/dead-letters")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(new ParameterizedTypeReference<>() {});
        assertNotNull(dlqList);
        assertTrue(dlqList.stream().anyMatch(d -> d.id().equals(dlq.getId())));

        DeadLetterEventView replayed = http.post().uri("/api/outbox/dead-letters/" + dlq.getId() + "/replay")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgA.token())
                .retrieve().body(DeadLetterEventView.class);
        assertNotNull(replayed);
        assertNotNull(replayed.replayedAt());
        assertTrue(outboxRepository.countByTenantIdAndStatus(orgA.user().tenantId(), OutboxStatus.PENDING) >= 1);

        // Tenant B cannot view or act on Tenant A alerts, incidents, or dead letters
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/alerts/" + g1.id())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                        .retrieve().toBodilessEntity()).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/incidents/" + incId + "/reopen")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                        .retrieve().toBodilessEntity()).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/outbox/dead-letters/" + dlq.getId() + "/replay")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + orgB.token())
                        .retrieve().toBodilessEntity()).getStatusCode());
    }

    private ServiceView createService(RestClient http, String jwt, String name, UUID appId, String tier) {
        return http.post().uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(name, "http://127.0.0.1:8095/health", 30, 2, null, null, appId, tier, "python-fastapi", "v1", null, null))
                .retrieve().body(ServiceView.class);
    }

    private void linkDep(RestClient http, String jwt, UUID src, UUID target) {
        http.post().uri("/api/services/dependencies")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateDependencyRequest(src, target))
                .retrieve().toBodilessEntity();
    }
}
