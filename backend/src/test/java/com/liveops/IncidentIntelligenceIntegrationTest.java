package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreatedApiKeyView;
import com.liveops.modules.intelligence.IncidentIntelligenceSnapshotRepository;
import com.liveops.modules.intelligence.IncidentSimilarityFeedbackRepository;
import com.liveops.modules.intelligence.IntelligenceDtos.*;
import com.liveops.modules.intelligence.MlClientService.ReleaseRiskResponseDto;
import com.liveops.modules.telemetry.TelemetryDtos.BatchMetricRequest;
import com.liveops.modules.telemetry.TelemetryDtos.IngestMetricRequest;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IncidentIntelligenceIntegrationTest {

    private static HttpServer mockMlServer;
    private static final AtomicBoolean forceMlFailure = new AtomicBoolean(false);
    private static final AtomicReference<String> lastSecretHeader = new AtomicReference<>("");

    static {
        try {
            mockMlServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockMlServer.createContext("/ml/v1/models/metadata", exchange -> respond(exchange, """
                    {"modelVersion":"ml-v1.0.0","evaluation":{"syntheticShopFlowEvaluation":true,"anomalyDetection":{"rocAuc":0.9112}}}
                    """));
            mockMlServer.createContext("/ml/v1/anomaly/detect", exchange -> respond(exchange, """
                    {"isAnomaly":true,"anomalyScore":6.84,"confidence":0.93,"detectorType":"ISOLATION_FOREST_ML","modelVersion":"ml-v1.0.0","insufficientData":false,"fallbackUsed":false,"message":"ShopFlow latency spike detected","contributingFeatures":[{"feature":"order_latency_ms","observedValue":720.0,"baselineMean":24.0,"zScore":6.84}]}
                    """));
            mockMlServer.createContext("/ml/v1/fingerprint", exchange -> respond(exchange, """
                    {"fingerprintHash":"a1b2c3d4e5f67890abcd1234","normalizedSignature":"payment-service|exhausted pool retry storm","topTokens":["retry","storm","pool"],"featureSummary":{"mode":"ml"},"modelVersion":"ml-v1.0.0"}
                    """));
            mockMlServer.createContext("/ml/v1/incidents/similar", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                // Extract first candidate incidentId if present
                String candidateId = extractJsonValue(body, "incidentId");
                if (candidateId == null) {
                    respond(exchange, """
                            {"matches":[],"insufficientData":true,"uncertainty":1.0,"modelVersion":"ml-v1.0.0"}
                            """);
                    return;
                }
                respond(exchange, """
                        {"matches":[{"incidentId":"%s","serviceName":"payment-service","title":"Historical retry storm exhausted DB pool","similarityScore":0.89,"sharedTokens":["retry","pool"],"resolutionNote":"Rolled back retry limit","evidence":["TF-IDF cosine=0.89","Same service (payment-service)"],"clusterId":"cluster-0","rationale":"Cluster cluster-0: Shared 2 tokens (TF-IDF=0.89)"}],"clusterCount":1,"insufficientData":false,"uncertainty":0.11,"modelVersion":"ml-v1.0.0"}
                        """.formatted(candidateId));
            });
            mockMlServer.createContext("/ml/v1/incidents/root-cause", exchange -> respond(exchange, """
                    {"candidates":[{"serviceId":null,"serviceName":"database","hypothesis":"Hypothesis: DB pool contention downstream of payment retry storm","score":0.82,"rankingReason":"Ranked via upstream dependency (+0.18), anomaly signal (+0.35)","evidence":["Observed anomaly on db_pool_usage_pct"],"caveat":"Correlational evidence (dependency proximity, anomaly timing, logs, alerts, commits) does not prove root causation."}],"insufficientData":false,"uncertainty":0.18,"modelVersion":"ml-v1.0.0"}
                    """));
            mockMlServer.createContext("/ml/v1/incidents/recurrence-risk", exchange -> respond(exchange, """
                    {"recurrenceProbability":0.64,"confidenceInterval":[0.48,0.80],"riskBand":"MEDIUM","scoringMode":"ML_LOGISTIC_REGRESSION","ruleBasedScore":0.52,"ruleBasedBand":"MEDIUM","insufficientData":false,"fallbackUsed":false,"contributingFactors":["High 30d frequency"],"disclaimer":"Synthetic ShopFlow calibration","modelVersion":"ml-v1.0.0"}
                    """));
            mockMlServer.createContext("/ml/v1/remediation/rank", exchange -> respond(exchange, """
                    {"rankedActions":[{"runbookId":"00000000-0000-0000-0000-000000000001","title":"Disable Retry Storm","actionLabel":"RESET_RETRY","score":0.91,"historicalSampleCount":0,"historicalSuccessRate":null,"insufficientHistory":true,"rationale":"Insufficient execution history; recommendation only"}],"insufficientData":false,"approvalRequired":true,"executionMode":"RECOMMENDATION_ONLY","modelVersion":"ml-v1.0.0"}
                    """));
            mockMlServer.createContext("/ml/v1/deployments/risk-score", exchange -> respond(exchange, """
                    {"riskScore":84.5,"decision":"BLOCK","confidence":0.93,"uncertainty":0.07,"scoringMode":"HYBRID_POLICY_AND_SIMILARITY","matchedHistoricalIncidents":[],"evidence":["Matched prior retry storm on payment-service","Regression check failed"],"policyViolations":["Regression prevention experiment failed"],"modelVersion":"ml-v1.0.0"}
                    """));
            mockMlServer.start();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start mock ML server", e);
        }
    }

    @DynamicPropertySource
    static void registerMlProperties(DynamicPropertyRegistry registry) {
        registry.add("liveops.health-check-enabled", () -> "false");
        registry.add("liveops.outbox-relay-enabled", () -> "false");
        registry.add("liveops.sla-scheduler-enabled", () -> "false");
        registry.add("liveops.telemetry.cleanup-enabled", () -> "false");
        registry.add("liveops.rate-limit.enabled", () -> "false");
        registry.add("liveops.ml.enabled", () -> "true");
        registry.add("liveops.ml.base-url", () -> "http://127.0.0.1:" + mockMlServer.getAddress().getPort());
        registry.add("liveops.ml.shared-secret", () -> "test-ml-secret-123");
        registry.add("liveops.ml.circuit-breaker-failure-threshold", () -> "2");
        registry.add("liveops.ml.circuit-breaker-open-seconds", () -> "20");
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:liveops_subprompt5_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH");
    }

    @AfterAll
    static void tearDownServer() {
        if (mockMlServer != null) {
            mockMlServer.stop(0);
        }
    }

    @LocalServerPort
    private int port;

    @Autowired private IncidentIntelligenceSnapshotRepository snapshotRepository;
    @Autowired private IncidentSimilarityFeedbackRepository feedbackRepository;
    @Autowired private AnomalyDetectionRepository anomalyRepository;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void fullMlIntegrationFlowIsolationFeedbackAndFallback() {
        forceMlFailure.set(false);
        RestClient http = client();

        // 1. Register tenant A owner + application + service + API key
        AuthResponse tenantAOwner = register(http, "owner-a-" + UUID.randomUUID() + "@liveops.test", "ShopFlow Org");
        AuthResponse tenantBOwner = register(http, "owner-b-" + UUID.randomUUID() + "@liveops.test", "Other Tenant Org");

        ApplicationView app = http.post()
                .uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new CreateApplicationRequest("ShopFlow", "shopflow-demo", "Demo app", null))
                .retrieve()
                .body(ApplicationView.class);
        assertNotNull(app);

        ServiceView paymentSvc = http.post()
                .uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new CreateServiceRequest(
                        "payment-service", "http://127.0.0.1:9999/health", 60, 2,
                        "shopflow-payment", null, app.id()))
                .retrieve()
                .body(ServiceView.class);
        assertNotNull(paymentSvc);

        CreatedApiKeyView apiKey = http.post()
                .uri("/api/v1/applications/" + app.id() + "/api-keys")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new CreateApiKeyRequest("ml-ingest"))
                .retrieve()
                .body(CreatedApiKeyView.class);
        assertNotNull(apiKey);

        // 2. Seed historical resolved incident in Tenant A
        IncidentView oldInc = http.post()
                .uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new CreateIncidentRequest(
                        paymentSvc.id(),
                        "Historical retry storm exhausted DB pool",
                        "Payment gateway timeout repeated retries",
                        IncidentSeverity.HIGH,
                        null))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(oldInc);
        http.post()
                .uri("/api/v1/incidents/" + oldInc.id() + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new ResolveIncidentRequest("Rolled back retry limit"))
                .retrieve()
                .body(IncidentView.class);

        // 3. Ingest 22 normal baseline samples, then spike sample to trigger ML IsolationForest detection & auto incident
        Instant base = Instant.now().minusSeconds(300);
        List<IngestMetricRequest> baselineBatch = new java.util.ArrayList<>();
        for (int i = 0; i < 22; i++) {
            baselineBatch.add(new IngestMetricRequest(
                    paymentSvc.id(), "order_latency_ms", 24.0 + (i % 2), "ms", Map.of(), base.plusSeconds(i * 5L)));
        }
        http.post()
                .uri("/api/v1/telemetry/metrics/batch")
                .header("X-LiveOps-Key", apiKey.rawKey())
                .body(new BatchMetricRequest(baselineBatch))
                .retrieve()
                .toBodilessEntity();

        http.post()
                .uri("/api/v1/telemetry/metrics")
                .header("X-LiveOps-Key", apiKey.rawKey())
                .body(new IngestMetricRequest(
                        paymentSvc.id(), "order_latency_ms", 720.0, "ms", Map.of(), Instant.now()))
                .retrieve()
                .toBodilessEntity();

        assertEquals("test-ml-secret-123", lastSecretHeader.get());
        var anomalies = anomalyRepository.findByTenantIdAndServiceIdOrderByDetectedAtDesc(
                tenantAOwner.user().tenantId(), paymentSvc.id(), PageRequest.of(0, 5));
        assertFalse(anomalies.isEmpty());
        assertEquals("ISOLATION_FOREST_ML", anomalies.getFirst().getDetectorType());
        assertFalse(anomalies.getFirst().isFallbackUsed());

        // 4. Create active incident and fetch computed ML intelligence
        IncidentView activeInc = http.post()
                .uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new CreateIncidentRequest(
                        paymentSvc.id(),
                        "Retry storm saturating payment DB pool",
                        "504 upstream gateway errors triggering DB exhaustion",
                        IncidentSeverity.CRITICAL,
                        null))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(activeInc);

        IncidentIntelligenceReportView report = http.get()
                .uri("/api/v1/incidents/" + activeInc.id() + "/intelligence")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .retrieve()
                .body(IncidentIntelligenceReportView.class);
        assertNotNull(report);
        assertEquals("ml-v1.0.0", report.modelVersion());
        assertEquals("a1b2c3d4e5f67890abcd1234", report.fingerprint().fingerprintHash());
        assertFalse(report.similarIncidents().isEmpty());
        assertFalse(report.rootCauseCandidates().isEmpty());
        assertTrue(report.rootCauseCandidates().getFirst().caveat().contains("does not prove root causation"));
        assertTrue(report.rootCauseCandidates().getFirst().rankingReason().startsWith("Ranked via"));
        assertFalse(report.rankedRemediations().isEmpty());
        assertTrue(report.rankedRemediations().getFirst().insufficientHistory());
        assertTrue(snapshotRepository.findByTenantIdAndIncidentId(
                tenantAOwner.user().tenantId(), activeInc.id()).isPresent());

        // 5. Submit similarity feedback and verify persistence on GET
        SimilarityFeedbackView fb = http.post()
                .uri("/api/v1/incidents/" + activeInc.id() + "/intelligence/feedback")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .body(new SimilarityFeedbackRequest(oldInc.id(), true, "Exact same retry storm root pattern"))
                .retrieve()
                .body(SimilarityFeedbackView.class);
        assertNotNull(fb);
        assertTrue(fb.helpful());
        assertEquals(1, feedbackRepository.findByTenantIdAndIncidentIdOrderByCreatedAtDesc(
                tenantAOwner.user().tenantId(), activeInc.id()).size());

        // 6. Cross-tenant isolation: Tenant B cannot view intelligence or inject Tenant A incidentId
        HttpClientErrorException notFoundEx = assertThrows(HttpClientErrorException.class, () ->
                http.get()
                        .uri("/api/v1/incidents/" + activeInc.id() + "/intelligence")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantBOwner.token())
                        .retrieve()
                        .toBodilessEntity());
        assertEquals(HttpStatus.NOT_FOUND, notFoundEx.getStatusCode());

        // 7. Model metadata + history endpoints
        Map<?, ?> metadata = http.get()
                .uri("/api/v1/intelligence/models")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .retrieve()
                .body(Map.class);
        assertNotNull(metadata);
        assertEquals("ml-v1.0.0", metadata.get("modelVersion"));

        List<IntelligenceHistorySummaryView> history = http.get()
                .uri("/api/v1/intelligence/history")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertNotNull(history);
        assertFalse(history.isEmpty());

        // 7b. Evaluate Release Risk via Spring Boot -> Python ML + cross-tenant service block
        ReleaseRiskResponseDto relRisk = http.post()
                .uri("/api/v1/intelligence/release-risk")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateReleaseRiskRequest(
                        paymentSvc.id(), "v2-bad-retry", "abc1234",
                        List.of("payment_retry.py"), 10, 9, 1, false, 40.0, 70.0, true))
                .retrieve()
                .body(ReleaseRiskResponseDto.class);
        assertNotNull(relRisk);
        assertEquals("BLOCK", relRisk.decision());
        assertEquals("ml-v1.0.0", relRisk.modelVersion());

        HttpClientErrorException crossTenantSvc = assertThrows(HttpClientErrorException.class, () ->
                http.post()
                        .uri("/api/v1/intelligence/release-risk")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantBOwner.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new EvaluateReleaseRiskRequest(
                                paymentSvc.id(), "v2", null, List.of(), 5, 5, 0, true, 40.0, 70.0, true))
                        .retrieve()
                        .toBodilessEntity());
        assertEquals(HttpStatus.NOT_FOUND, crossTenantSvc.getStatusCode());

        // 8. Simulate ML outage -> circuit breaker trips -> deterministic Java fallback succeeds gracefully
        forceMlFailure.set(true);
        IncidentIntelligenceReportView fallbackReport = http.post()
                .uri("/api/v1/incidents/" + activeInc.id() + "/intelligence/refresh")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .retrieve()
                .body(IncidentIntelligenceReportView.class);
        assertNotNull(fallbackReport);
        assertTrue(fallbackReport.fallbackUsed());
        assertEquals("java-fallback-v1", fallbackReport.modelVersion());
        assertEquals("INSUFFICIENT_DATA", fallbackReport.recurrenceRisk().riskBand());
        assertEquals("RULE_BASED_HEURISTIC", fallbackReport.recurrenceRisk().scoringMode());
        assertNotNull(fallbackReport.recurrenceRisk().ruleBasedScore());
        assertTrue(fallbackReport.recurrenceRisk().insufficientData());

        ReleaseRiskResponseDto fallbackRelease = http.post()
                .uri("/api/v1/intelligence/release-risk")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tenantAOwner.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateReleaseRiskRequest(
                        paymentSvc.id(), "v2-clean", "fff111", List.of("README.md"), 8, 8, 0, true, 40.0, 70.0, true))
                .retrieve()
                .body(ReleaseRiskResponseDto.class);
        assertNotNull(fallbackRelease);
        assertEquals("java-fallback-v1", fallbackRelease.modelVersion());
    }

    private AuthResponse register(RestClient http, String email, String orgName) {
        return http.post()
                .uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(orgName, "Engineer User", email, "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        String secret = exchange.getRequestHeaders().getFirst("X-LiveOps-ML-Secret");
        if (secret != null) {
            lastSecretHeader.set(secret);
        }
        if (forceMlFailure.get()) {
            byte[] err = "{\"detail\":\"simulated outage\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(500, err.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(err);
            }
            return;
        }
        byte[] bytes = json.strip().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String extractJsonValue(String json, String key) {
        String marker = "\"" + key + "\":\"";
        int idx = json.indexOf(marker);
        if (idx < 0) return null;
        // Skip target section if candidates array follows
        int candidatesIdx = json.indexOf("\"candidates\":[");
        if (candidatesIdx >= 0) {
            int candKey = json.indexOf(marker, candidatesIdx);
            if (candKey >= 0) {
                idx = candKey;
            }
        }
        int start = idx + marker.length();
        int end = json.indexOf('"', start);
        return end > start ? json.substring(start, end) : null;
    }
}
