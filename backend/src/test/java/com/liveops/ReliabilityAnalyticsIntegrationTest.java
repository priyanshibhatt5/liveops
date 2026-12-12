package com.liveops;

import com.liveops.domain.HealthCheckLog;
import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.analytics.AnalyticsDtos.ReliabilityAnalyticsView;
import com.liveops.modules.anomaly.AnomalyDetection;
import com.liveops.modules.anomaly.AnomalyDetectionRepository;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.deployments.DeploymentDtos.EvaluateDeploymentRequest;
import com.liveops.modules.deployments.DeploymentDtos.DeploymentAssessmentView;
import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.ScenarioStatus;
import com.liveops.modules.intelligence.IntelligenceDtos.*;
import com.liveops.repository.HealthCheckLogRepository;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReliabilityAnalyticsIntegrationTest {

    private static final HttpServer mockTarget;

    static {
        try {
            mockTarget = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockTarget.setExecutor(Executors.newCachedThreadPool());
            mockTarget.createContext("/health", exchange -> respond(exchange, 200, "{\"status\":\"HEALTHY\"}"));
            mockTarget.createContext("/faults/inject", exchange -> respond(exchange, 200, "{\"status\":\"INJECTED\"}"));
            mockTarget.createContext("/faults/reset", exchange -> respond(exchange, 200, "{\"status\":\"RESET\"}"));
            mockTarget.createContext("/metrics", exchange -> respond(exchange, 200,
                    "# TYPE shopflow_requests_total counter\nshopflow_requests_total 5\nshopflow_http_500_total 0\nshopflow_latency_ms 42.0\n"));
            mockTarget.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    @AfterAll
    static void shutdownServer() {
        mockTarget.stop(0);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private HealthCheckLogRepository healthCheckLogRepository;

    @Autowired
    private AnomalyDetectionRepository anomalyDetectionRepository;

    private RestClient client;

    @BeforeEach
    void setUp() {
        client = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + port)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Test
    void computesRealMetricsAndEnforcesAllFiltersAndTenantIsolation() {
        String baseUrl = "http://127.0.0.1:" + mockTarget.getAddress().getPort();
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        AuthResponse ownerA = client.post()
                .uri("/api/v1/auth/register")
                .body(new RegisterRequest("Analytics Co " + suffix, "Owner A", "analytics-a-" + suffix + "@test.io", "Pass12345!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(ownerA);
        String jwtA = ownerA.token();

        AuthResponse ownerB = client.post()
                .uri("/api/v1/auth/register")
                .body(new RegisterRequest("Isolated Co " + suffix, "Owner B", "analytics-b-" + suffix + "@test.io", "Pass12345!"))
                .retrieve()
                .body(AuthResponse.class);
        assertNotNull(ownerB);

        // Two distinct apps and services in Tenant A
        ApplicationView appPayments = client.post()
                .uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateApplicationRequest("Payments App", "STAGING", "https://github.com/org/pay", null))
                .retrieve()
                .body(ApplicationView.class);
        ApplicationView appOrders = client.post()
                .uri("/api/v1/applications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateApplicationRequest("Orders App", "STAGING", "https://github.com/org/ord", null))
                .retrieve()
                .body(ApplicationView.class);
        assertNotNull(appPayments);
        assertNotNull(appOrders);

        ServiceView paySvc = client.post()
                .uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateServiceRequest("payment-service", baseUrl + "/health", 30, 3, "org/pay", null, appPayments.id(), "CRITICAL", "python", "1.0.0", null, Map.of()))
                .retrieve()
                .body(ServiceView.class);
        ServiceView ordSvc = client.post()
                .uri("/api/services")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateServiceRequest("order-service", baseUrl + "/health", 30, 3, "org/ord", null, appOrders.id(), "STANDARD", "python", "1.0.0", null, Map.of()))
                .retrieve()
                .body(ServiceView.class);
        assertNotNull(paySvc);
        assertNotNull(ordSvc);

        // Create inc1, acknowledge & resolve FIRST, then create recurring inc2 with shared fingerprint
        IncidentView inc1 = client.post()
                .uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateIncidentRequest(paySvc.id(), "Payment timeout DB exhaustion", "Connection pool exhausted", IncidentSeverity.CRITICAL, "fp-pay-timeout"))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(inc1);

        client.post().uri("/api/v1/incidents/" + inc1.id() + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA).retrieve().toBodilessEntity();
        client.post().uri("/api/v1/incidents/" + inc1.id() + "/resolve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new ResolveIncidentRequest("Reset connection pool cleanly"))
                .retrieve().toBodilessEntity();

        IncidentView inc2 = client.post()
                .uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateIncidentRequest(paySvc.id(), "Payment timeout DB exhaustion", "Second occurrence", IncidentSeverity.CRITICAL, "fp-pay-timeout"))
                .retrieve()
                .body(IncidentView.class);
        IncidentView incOrd = client.post()
                .uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new CreateIncidentRequest(ordSvc.id(), "Order latency minor", "Slight queue delay", IncidentSeverity.LOW, "fp-order-delay"))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(inc2);
        assertNotNull(incOrd);
        assertNotEquals(inc1.id(), inc2.id());

        // Compute intelligence + record explicit helpful/unhelpful similarity feedback
        client.get().uri("/api/v1/incidents/" + inc2.id() + "/intelligence")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .retrieve().body(IncidentIntelligenceReportView.class);
        client.post().uri("/api/v1/incidents/" + inc2.id() + "/intelligence/feedback")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new SimilarityFeedbackRequest(inc1.id(), true, "Matched identical DB timeout outage"))
                .retrieve().toBodilessEntity();

        // Health checks + Anomaly records (3 healthy, 1 failed => 75% availability on paySvc; 2 anomalies, 1 anomalous)
        Instant now = Instant.now();
        UUID tenantA = ownerA.user().tenantId();
        healthCheckLogRepository.saveAll(List.of(
                new HealthCheckLog(UUID.randomUUID(), tenantA, paySvc.id(), true, 200, 18, "OK", now.minusSeconds(120)),
                new HealthCheckLog(UUID.randomUUID(), tenantA, paySvc.id(), true, 200, 22, "OK", now.minusSeconds(90)),
                new HealthCheckLog(UUID.randomUUID(), tenantA, paySvc.id(), true, 200, 20, "OK", now.minusSeconds(60)),
                new HealthCheckLog(UUID.randomUUID(), tenantA, paySvc.id(), false, 503, 500, "Timeout", now.minusSeconds(30))
        ));
        anomalyDetectionRepository.saveAll(List.of(
                new AnomalyDetection(UUID.randomUUID(), tenantA, appPayments.id(), paySvc.id(), "latency_ms", 0.91, true, 0.95, "ISOLATION_FOREST", "ml-v1.0.0", "[\"latency_ms\"]", false, now.minusSeconds(40)),
                new AnomalyDetection(UUID.randomUUID(), tenantA, appOrders.id(), ordSvc.id(), "latency_ms", 0.12, false, 0.90, "Z_SCORE", "fallback-v1", "[]", true, now.minusSeconds(20))
        ));

        // Create and approve scenario on paySvc, then evaluate deployment risk
        FailureScenarioView scenario = client.post()
                .uri("/api/v1/regression/incidents/" + inc1.id() + "/generate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new GenerateScenarioRequest("STAGING", ExperimentFailureType.PAYMENT_TIMEOUT, "Derived payment regression test"))
                .retrieve()
                .body(FailureScenarioView.class);
        assertNotNull(scenario);

        client.post()
                .uri("/api/v1/regression/scenarios/" + scenario.id() + "/approve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new ApproveScenarioRequest("Ready for staging verification"))
                .retrieve()
                .toBodilessEntity();

        DeploymentAssessmentView deployment = client.post()
                .uri("/api/v1/deployments/evaluate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .body(new EvaluateDeploymentRequest(
                        paySvc.id(),
                        "org/pay",
                        99,
                        "deadbeef123",
                        "v1.0.1",
                        "PULL_REQUEST",
                        "STAGING",
                        List.of("services/payment/retry-policy.yml"),
                        baseUrl
                ))
                .retrieve()
                .body(DeploymentAssessmentView.class);
        assertNotNull(deployment);

        // Query unfiltered reliability analytics for Tenant A
        ReliabilityAnalyticsView full = client.get()
                .uri("/api/v1/analytics/reliability")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .retrieve()
                .body(ReliabilityAnalyticsView.class);
        assertNotNull(full);
        assertEquals(3, full.summary().totalIncidents());
        assertEquals(1, full.summary().resolvedIncidents());
        assertTrue(full.summary().overallAvailabilityPercent() > 50.0 && full.summary().overallAvailabilityPercent() < 100.0);
        assertTrue(full.summary().recurringIncidentCount() >= 2);
        assertEquals(2, full.anomalyFrequency().totalEvaluated());
        assertEquals(1, full.anomalyFrequency().totalAnomalous());
        assertEquals(50.0, full.anomalyFrequency().anomalyRatePercent());
        assertTrue(full.rootCausePerformance().snapshotsComputed() >= 1);
        assertEquals(1, full.rootCausePerformance().totalFeedbackCount());
        assertEquals(100.0, full.rootCausePerformance().operatorHelpfulRatePercent());
        assertEquals(0.0, full.falsePositiveMetrics().feedbackFalsePositiveRatePercent());
        assertFalse(full.falsePositiveMetrics().insufficientFeedbackData());
        assertEquals(1, full.deploymentRisk().totalAssessments());
        assertFalse(full.incidentFrequency().isEmpty());

        // Filter by applicationId (Payments App) + severity CRITICAL
        ReliabilityAnalyticsView payCrit = client.get()
                .uri("/api/v1/analytics/reliability?applicationId=" + appPayments.id() + "&severity=CRITICAL")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .retrieve()
                .body(ReliabilityAnalyticsView.class);
        assertNotNull(payCrit);
        assertEquals(1, payCrit.filters().servicesMatchedCount());
        assertEquals(2, payCrit.summary().totalIncidents());
        assertEquals(1, payCrit.serviceAvailability().size());
        assertTrue(payCrit.serviceAvailability().get(0).availabilityPercent() > 50.0
                && payCrit.serviceAvailability().get(0).availabilityPercent() < 100.0);
        assertEquals(1, payCrit.serviceAvailability().get(0).totalChecks() - payCrit.serviceAvailability().get(0).healthyChecks());

        // Out-of-range date window returns 0 incidents
        Instant oldFrom = Instant.now().minus(90, ChronoUnit.DAYS);
        Instant oldTo = Instant.now().minus(60, ChronoUnit.DAYS);
        ReliabilityAnalyticsView emptyWindow = client.get()
                .uri("/api/v1/analytics/reliability?from=" + oldFrom + "&to=" + oldTo)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                .retrieve()
                .body(ReliabilityAnalyticsView.class);
        assertNotNull(emptyWindow);
        assertEquals(0, emptyWindow.summary().totalIncidents());
        assertEquals(0, emptyWindow.anomalyFrequency().totalEvaluated());

        // Invalid date window -> 400
        HttpClientErrorException badRange = assertThrows(HttpClientErrorException.class, () ->
                client.get()
                        .uri("/api/v1/analytics/reliability?from=" + now + "&to=" + oldTo)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                        .retrieve()
                        .toBodilessEntity());
        assertEquals(HttpStatus.BAD_REQUEST, badRange.getStatusCode());

        // Cross-organization filter attempt -> 403 Forbidden
        HttpClientErrorException crossOrg = assertThrows(HttpClientErrorException.class, () ->
                client.get()
                        .uri("/api/v1/analytics/reliability?organizationId=" + ownerB.user().tenantId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
                        .retrieve()
                        .toBodilessEntity());
        assertEquals(HttpStatus.FORBIDDEN, crossOrg.getStatusCode());

        // Tenant B analytics remain completely isolated (0 records)
        ReliabilityAnalyticsView tenantBView = client.get()
                .uri("/api/v1/analytics/reliability")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerB.token())
                .retrieve()
                .body(ReliabilityAnalyticsView.class);
        assertNotNull(tenantBView);
        assertEquals(0, tenantBView.summary().totalIncidents());
        assertEquals(0, tenantBView.deploymentRisk().totalAssessments());
    }
}
