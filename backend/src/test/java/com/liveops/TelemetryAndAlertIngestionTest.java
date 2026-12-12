package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import com.liveops.modules.alerts.AlertDtos.*;
import com.liveops.modules.alerts.AlertRecord;
import com.liveops.modules.alerts.AlertRecordRepository;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.anomaly.BaselineAnomalyService.AnomalyDetectionView;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreatedApiKeyView;
import com.liveops.modules.audit.AuditLogRepository;
import com.liveops.modules.telemetry.MetricSampleRepository;
import com.liveops.modules.telemetry.ServiceLogRepository;
import com.liveops.modules.telemetry.TelemetryDtos.*;
import com.liveops.modules.telemetry.TelemetryRetentionScheduler;
import com.liveops.repository.IncidentRepository;
import com.liveops.web.dto.AuthDtos.AuthResponse;
import com.liveops.web.dto.AuthDtos.RegisterRequest;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.ServiceDtos.CreateServiceRequest;
import com.liveops.web.dto.ServiceDtos.ServiceView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "liveops.telemetry.cleanup-enabled=false",
        "liveops.telemetry.max-batch-size=20",
        "liveops.rate-limit.enabled=true",
        "liveops.rate-limit.requests-per-minute=50",
        "spring.datasource.url=jdbc:h2:mem:liveops_phase3_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class TelemetryAndAlertIngestionTest {

    @LocalServerPort
    private int port;

    @Autowired private MetricSampleRepository metricRepository;
    @Autowired private ServiceLogRepository logRepository;
    @Autowired private AlertRecordRepository alertRepository;
    @Autowired private AnomalyDetectionRepository anomalyRepository;
    @Autowired private IncidentRepository incidentRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private TelemetryRetentionScheduler retentionScheduler;
    @Autowired private JdbcTemplate jdbcTemplate;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void fullTelemetryLogAndAlertmanagerWorkflowWithIsolationIdempotencyAndRateLimiting() {
        RestClient http = client();

        // Provision Tenant A (App1 + App2) and Tenant B (AppB)
        AuthResponse tenantA = register(http, "Telemetry Alpha", "Alice Owner", "alice-telemetry@alpha.io");
        AuthResponse tenantB = register(http, "Telemetry Beta", "Bob Owner", "bob-telemetry@beta.io");

        ApplicationView appA1 = createApp(http, tenantA.token(), "ShopFlow Core");
        ApplicationView appA2 = createApp(http, tenantA.token(), "Admin Billing");
        ApplicationView appB = createApp(http, tenantB.token(), "Beta Payments");

        ServiceView svcA1 = createService(http, tenantA.token(), "payment-service", "http://localhost:8095/health", appA1.id());
        ServiceView svcB = createService(http, tenantB.token(), "beta-checkout", "http://localhost:8096/health", appB.id());

        CreatedApiKeyView keyA1 = createApiKey(http, tenantA.token(), appA1.id(), "ShopFlow Agent");
        CreatedApiKeyView keyA2 = createApiKey(http, tenantA.token(), appA2.id(), "Billing Agent");
        CreatedApiKeyView keyB = createApiKey(http, tenantB.token(), appB.id(), "Beta Agent");

        // 1. Valid single metric ingestion + baseline anomaly detection threshold safety
        MetricSampleView firstMetric = http.post().uri("/api/v1/telemetry/metrics")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestMetricRequest(
                        svcA1.id(),
                        "http.server.latency.p95",
                        42.5,
                        "ms",
                        Map.of("route", "/checkout", "env", "staging"),
                        Instant.now().minusSeconds(60)
                ))
                .retrieve()
                .body(MetricSampleView.class);
        assertNotNull(firstMetric);
        assertEquals(svcA1.id(), firstMetric.serviceId());
        assertEquals("ms", firstMetric.unit());

        // Under 10 samples -> no premature anomaly detection row
        assertTrue(anomalyRepository.findByTenantIdAndServiceIdOrderByDetectedAtDesc(
                tenantA.user().tenantId(), svcA1.id(), org.springframework.data.domain.PageRequest.of(0, 10)).isEmpty());

        // Seed 11 normal baseline samples via batch ingestion
        List<IngestMetricRequest> baselineBatch = java.util.stream.IntStream.range(0, 11)
                .mapToObj(i -> new IngestMetricRequest(
                        svcA1.id(),
                        "http.server.latency.p95",
                        40.0 + (i % 3),
                        "ms",
                        Map.of("route", "/checkout"),
                        Instant.now().minusSeconds(50L - i)
                ))
                .toList();
        ResponseEntity<BatchIngestionResult> baselineResp = http.post().uri("/api/v1/telemetry/metrics/batch")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BatchMetricRequest(baselineBatch))
                .retrieve()
                .toEntity(BatchIngestionResult.class);
        assertEquals(HttpStatus.ACCEPTED, baselineResp.getStatusCode());
        assertNotNull(baselineResp.getBody());
        assertEquals(11, baselineResp.getBody().acceptedCount());
        assertEquals(0, baselineResp.getBody().rejectedCount());

        // Single extreme spike now triggers Z-score baseline anomaly persistence
        http.post().uri("/api/v1/telemetry/metrics")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestMetricRequest(
                        svcA1.id(), "http.server.latency.p95", 1450.0, "ms", Map.of("route", "/checkout"), Instant.now()))
                .retrieve()
                .toBodilessEntity();

        List<AnomalyDetectionView> anomalies = http.get()
                .uri("/api/v1/telemetry/anomalies?serviceId=" + svcA1.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(anomalies);
        assertEquals(1, anomalies.size());
        assertTrue(anomalies.getFirst().isAnomaly());
        assertTrue(anomalies.getFirst().fallbackUsed());

        // 2. Partial batch metric failure (207 Multi-Status) reports exact index error
        ResponseEntity<BatchIngestionResult> partialResp = http.post().uri("/api/v1/telemetry/metrics/batch")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BatchMetricRequest(List.of(
                        new IngestMetricRequest(svcA1.id(), "db.pool.usage_pct", 62.0, "percent", null, null),
                        new IngestMetricRequest(svcA1.id(), "db.pool.usage_pct", 88.0, "bogus_unit", null, null)
                )))
                .retrieve()
                .toEntity(BatchIngestionResult.class);
        assertEquals(HttpStatus.MULTI_STATUS, partialResp.getStatusCode());
        assertNotNull(partialResp.getBody());
        assertEquals(1, partialResp.getBody().acceptedCount());
        assertEquals(1, partialResp.getBody().rejectedCount());
        assertEquals(1, partialResp.getBody().errors().getFirst().index());

        // 3. Valid single + batch log ingestion and time-range retrieval
        ServiceLogView logView = http.post().uri("/api/v1/telemetry/logs")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestLogRequest(
                        svcA1.id(),
                        "ERROR",
                        "Gateway timeout while charging card",
                        "trace-abc-123",
                        "span-99",
                        Map.of("gateway", "stripe-sim", "retryAttempt", 3),
                        Instant.now().minusSeconds(5)
                ))
                .retrieve()
                .body(ServiceLogView.class);
        assertNotNull(logView);
        assertEquals("ERROR", logView.level().name());

        ResponseEntity<BatchIngestionResult> logBatchResp = http.post().uri("/api/v1/telemetry/logs/batch")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BatchLogRequest(List.of(
                        new IngestLogRequest(svcA1.id(), "INFO", "Retry backoff scheduled", "trace-abc-123", null, null, null),
                        new IngestLogRequest(svcA1.id(), "WARN", "Connection pool at 85%", "trace-abc-123", null, null, null)
                )))
                .retrieve()
                .toEntity(BatchIngestionResult.class);
        assertEquals(HttpStatus.ACCEPTED, logBatchResp.getStatusCode());

        List<ServiceLogView> errorLogs = http.get()
                .uri("/api/v1/telemetry/logs?serviceId=" + svcA1.id() + "&level=ERROR")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(errorLogs);
        assertEquals(1, errorLogs.size());

        List<MetricSampleView> queriedMetrics = http.get()
                .uri("/api/v1/telemetry/metrics?serviceId=" + svcA1.id() + "&metricName=http.server.latency.p95&limit=20")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(queriedMetrics);
        assertEquals(13, queriedMetrics.size());

        // 4. Invalid payloads -> 400 Bad Request
        HttpClientErrorException badUnit = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(svcA1.id(), "cpu.usage", Double.NaN, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.BAD_REQUEST, badUnit.getStatusCode());

        HttpClientErrorException malformedJson = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{invalid-json")
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.BAD_REQUEST, malformedJson.getStatusCode());

        // Missing or invalid credentials on Alertmanager webhook -> 401 Unauthorized
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("UnauthAm", "fp-unauth-am", "2026-12-11T10:00:00Z", null))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer lo_live_bogus_alertmanager_key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("BadBearerAm", "fp-bad-bearer-am", "2026-12-11T10:00:00Z", null))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        // 5. Unknown monitored service -> 404 Not Found
        UUID unknownSvc = UUID.randomUUID();
        HttpClientErrorException unknownMetricSvc = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(unknownSvc, "cpu.usage", 10.0, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, unknownMetricSvc.getStatusCode());

        HttpClientErrorException unknownWebhookKey = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/svc_does_not_exist")
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("UnknownSvc", "fp-unknown", "2026-12-11T10:00:00Z", null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, unknownWebhookKey.getStatusCode());

        // 6. Cross-tenant & cross-application isolation -> 403 Forbidden
        HttpClientErrorException crossTenantIngest = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", keyB.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(svcA1.id(), "cpu.usage", 55.0, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, crossTenantIngest.getStatusCode());

        HttpClientErrorException crossAppSameTenant = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/logs")
                        .header("X-LiveOps-Key", keyA2.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestLogRequest(svcA1.id(), "INFO", "Cross-app attempt", null, null, null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, crossAppSameTenant.getStatusCode());

        HttpClientErrorException spoofedTenantField = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(
                                tenantB.user().tenantId(), appB.id(), svcA1.id(), "cpu.usage", 12.0, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, spoofedTenantField.getStatusCode());

        HttpClientErrorException crossTenantWebhookLabel = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("CrossTenant", "fp-cross", "2026-12-11T10:00:00Z", svcB.serviceKey()))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.FORBIDDEN, crossTenantWebhookLabel.getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .header("X-LiveOps-Key", keyB.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("CrossTenantHeader", "fp-cross-hdr", "2026-12-11T10:00:00Z", null))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                        .header("X-LiveOps-Key", keyA2.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(firingAlertmanagerPayload("CrossAppHeader", "fp-cross-app", "2026-12-11T10:00:00Z", null))
                        .retrieve()
                        .toBodilessEntity()
        ).getStatusCode());

        // Tenant B cannot query Tenant A telemetry
        HttpClientErrorException crossTenantQuery = assertThrows(HttpClientErrorException.class, () ->
                http.get().uri("/api/v1/telemetry/metrics?serviceId=" + svcA1.id())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantB.token())
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.NOT_FOUND, crossTenantQuery.getStatusCode());

        // 7. Authenticated API Alert ingestion with Idempotency-Key
        AlertRecordView apiAlert1 = http.post().uri("/api/v1/telemetry/alerts")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .header("Idempotency-Key", "payment-idem-001")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestAlertRequest(
                        null, null, svcA1.id(), null, "HighErrorRate", "fp-err-rate", "FIRING",
                        IncidentSeverity.HIGH, "5xx error rate > 5%", "Spiked on /charge",
                        Map.of("env", "staging"), Map.of(), null, Instant.now().minusSeconds(10), null
                ))
                .retrieve()
                .body(AlertRecordView.class);
        assertNotNull(apiAlert1);
        assertFalse(apiAlert1.duplicate());
        assertNotNull(apiAlert1.incidentId());

        AlertRecordView apiAlertRetry = http.post().uri("/api/v1/telemetry/alerts")
                .header("X-LiveOps-Key", keyA1.rawKey())
                .header("Idempotency-Key", "payment-idem-001")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new IngestAlertRequest(
                        null, null, svcA1.id(), null, "HighErrorRate", "fp-err-rate", "FIRING",
                        IncidentSeverity.HIGH, "5xx error rate > 5%", "Spiked on /charge",
                        Map.of("env", "staging"), Map.of(), null, Instant.now().minusSeconds(10), null
                ))
                .retrieve()
                .body(AlertRecordView.class);
        assertNotNull(apiAlertRetry);
        assertTrue(apiAlertRetry.duplicate());
        assertEquals(apiAlert1.id(), apiAlertRetry.id());

        // 8. Alertmanager v4 Firing -> Duplicate Suppression -> Resolved Lifecycle
        String startsAt = "2026-12-11T10:15:00Z";
        String endsAt = "2026-12-11T10:21:00Z";
        String amFingerprint = "am-db-pool-exhausted-01";

        AlertmanagerIngestResponse amFiring = http.post()
                .uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(firingAlertmanagerPayload("DbPoolExhaustion", amFingerprint, startsAt, null))
                .retrieve()
                .body(AlertmanagerIngestResponse.class);
        assertNotNull(amFiring);
        assertEquals(1, amFiring.processedAlerts());
        assertEquals(0, amFiring.duplicateAlerts());
        UUID amIncidentId = amFiring.alerts().getFirst().incidentId();
        assertNotNull(amIncidentId);

        // Retrying the exact same Alertmanager firing delivery (also testing Prometheus Alertmanager Bearer header support) does NOT create duplicates
        AlertmanagerIngestResponse amDuplicateRetry = http.post()
                .uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(firingAlertmanagerPayload("DbPoolExhaustion", amFingerprint, startsAt, null))
                .retrieve()
                .body(AlertmanagerIngestResponse.class);
        assertNotNull(amDuplicateRetry);
        assertEquals(0, amDuplicateRetry.processedAlerts());
        assertEquals(1, amDuplicateRetry.duplicateAlerts());
        assertEquals(1L, alertRepository.countByTenantIdAndFingerprint(tenantA.user().tenantId(), amFingerprint));
        assertEquals(1, incidentRepository.findByIdAndTenantId(amIncidentId, tenantA.user().tenantId()).orElseThrow().getAlertCount());

        // Resolved Alertmanager webhook closes the active Incident and records the RESOLVED transition
        AlertmanagerIngestResponse amResolved = http.post()
                .uri("/api/v1/webhooks/alertmanager/" + svcA1.serviceKey())
                .header("X-LiveOps-Key", keyA1.rawKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(resolvedAlertmanagerPayload("DbPoolExhaustion", amFingerprint, startsAt, endsAt))
                .retrieve()
                .body(AlertmanagerIngestResponse.class);
        assertNotNull(amResolved);
        assertEquals(1, amResolved.processedAlerts());
        assertEquals(1, amResolved.resolvedAlerts());

        IncidentView closedIncident = http.get().uri("/api/incidents/" + amIncidentId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(closedIncident);
        assertEquals(IncidentStatus.RESOLVED, closedIncident.status());
        assertEquals(2L, alertRepository.countByTenantIdAndFingerprint(tenantA.user().tenantId(), amFingerprint));

        // 9. Database unique constraint enforcement on direct duplicate alert_records insert
        AlertRecord existingAlert = alertRepository.findById(amFiring.alerts().getFirst().id()).orElseThrow();
        assertThrows(DataIntegrityViolationException.class, () -> {
            AlertRecord duplicateRow = new AlertRecord(
                    UUID.randomUUID(),
                    existingAlert.getTenantId(),
                    existingAlert.getApplicationId(),
                    existingAlert.getServiceId(),
                    null,
                    existingAlert.getIdempotencyKey(),
                    existingAlert.getFingerprint(),
                    "ALERTMANAGER",
                    AlertRecord.AlertRecordStatus.FIRING,
                    IncidentSeverity.HIGH,
                    "DuplicateCheck",
                    "Should fail unique constraint",
                    null, "{}", "{}", null,
                    Instant.now(), null, Instant.now()
            );
            alertRepository.saveAndFlush(duplicateRow);
        });

        // 10. Invalid & Revoked API key rejection (401)
        HttpClientErrorException badKey = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", "lo_live_invalid_secret_key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(svcA1.id(), "cpu.usage", 5.0, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.UNAUTHORIZED, badKey.getStatusCode());

        http.delete().uri("/api/v1/applications/" + appA2.id() + "/api-keys/" + keyA2.metadata().id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantA.token())
                .retrieve()
                .toBodilessEntity();
        HttpClientErrorException revokedKey = assertThrows(HttpClientErrorException.class, () ->
                http.post().uri("/api/v1/telemetry/metrics")
                        .header("X-LiveOps-Key", keyA2.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestMetricRequest(svcA1.id(), "cpu.usage", 5.0, "percent", null, null))
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.UNAUTHORIZED, revokedKey.getStatusCode());
        assertFalse(auditLogRepository.findByTenantIdAndActionOrderByCreatedAtDesc(
                tenantA.user().tenantId(), "API_KEY_REJECTED_REVOKED", org.springframework.data.domain.PageRequest.of(0, 10)).isEmpty());

        // 11. Retention cleanup removes expired rows while keeping fresh rows
        UUID expiredMetricId = UUID.randomUUID();
        Instant expiredTime = Instant.now().minus(30, ChronoUnit.DAYS);
        jdbcTemplate.update(
                "INSERT INTO metric_samples (id, tenant_id, application_id, service_id, metric_name, metric_value, unit, labels_json, recorded_at, ingested_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                expiredMetricId, tenantA.user().tenantId(), appA1.id(), svcA1.id(), "old.metric", 1.0, "count", "{}",
                Timestamp.from(expiredTime), Timestamp.from(expiredTime)
        );
        TelemetryRetentionScheduler.RetentionResult purgeResult = retentionScheduler.purgeExpiredTelemetry();
        assertEquals(1, purgeResult.deletedMetrics());
        assertTrue(metricRepository.findById(expiredMetricId).isEmpty());
        assertTrue(metricRepository.findById(firstMetric.id()).isPresent());

        // 12. Rate limiting blocks ingestion bursts (> 50 rpm configured on this test context) with 429
        boolean rateLimited = false;
        for (int i = 0; i < 65; i++) {
            try {
                http.post().uri("/api/v1/telemetry/logs")
                        .header("X-LiveOps-Key", keyA1.rawKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new IngestLogRequest(svcA1.id(), "DEBUG", "Burst item " + i, null, null, null, null))
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException ex) {
                if (ex.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                    rateLimited = true;
                    assertNotNull(ex.getResponseHeaders().getFirst("Retry-After"));
                    break;
                }
                throw ex;
            }
        }
        assertTrue(rateLimited, "Expected 429 Too Many Requests under ingestion burst");
    }

    private AuthResponse register(RestClient http, String org, String name, String email) {
        return http.post().uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(org, name, email, "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
    }

    private ApplicationView createApp(RestClient http, String jwt, String name) {
        return http.post().uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest(name, "staging", null, null))
                .retrieve()
                .body(ApplicationView.class);
    }

    private ServiceView createService(RestClient http, String jwt, String name, String healthUrl, UUID appId) {
        return http.post().uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(name, healthUrl, 30, 2, null, null, appId))
                .retrieve()
                .body(ServiceView.class);
    }

    private CreatedApiKeyView createApiKey(RestClient http, String jwt, UUID appId, String name) {
        return http.post().uri("/api/v1/applications/" + appId + "/api-keys")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApiKeyRequest(name))
                .retrieve()
                .body(CreatedApiKeyView.class);
    }

    private AlertmanagerWebhookRequest firingAlertmanagerPayload(
            String alertName, String fingerprint, String startsAt, String overrideServiceKey) {
        Map<String, String> labels = new java.util.HashMap<>();
        labels.put("alertname", alertName);
        labels.put("severity", "critical");
        labels.put("service", "payment-service");
        if (overrideServiceKey != null) {
            labels.put("service_key", overrideServiceKey);
        }
        return new AlertmanagerWebhookRequest(
                "liveops-critical",
                "firing",
                List.of(new AlertmanagerAlert(
                        "firing",
                        labels,
                        Map.of("summary", alertName + " triggered", "description", "Simulated Alertmanager firing payload"),
                        startsAt,
                        "0001-01-01T00:00:00Z",
                        "http://prometheus:9090/graph",
                        fingerprint
                )),
                Map.of("alertname", alertName),
                Map.of("cluster", "shopflow-staging"),
                Map.of(),
                "http://alertmanager:9093",
                "4",
                "{}:{alertname=\"" + alertName + "\"}",
                0
        );
    }

    private AlertmanagerWebhookRequest resolvedAlertmanagerPayload(
            String alertName, String fingerprint, String startsAt, String endsAt) {
        return new AlertmanagerWebhookRequest(
                "liveops-critical",
                "resolved",
                List.of(new AlertmanagerAlert(
                        "resolved",
                        Map.of("alertname", alertName, "severity", "critical", "service", "payment-service"),
                        Map.of("summary", alertName + " resolved", "description", "Pool utilization returned to normal"),
                        startsAt,
                        endsAt,
                        "http://prometheus:9090/graph",
                        fingerprint
                )),
                Map.of("alertname", alertName),
                Map.of("cluster", "shopflow-staging"),
                Map.of(),
                "http://alertmanager:9093",
                "4",
                "{}:{alertname=\"" + alertName + "\"}",
                0
        );
    }
}
