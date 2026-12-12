package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.remediation.RemediationActionType;
import com.liveops.modules.remediation.RemediationDtos.*;
import com.liveops.modules.remediation.RemediationStatus;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.OperationsDtos.*;
import com.liveops.web.dto.ServiceDtos.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SafeRemediationIntegrationTest {

    private static final HttpServer mockTarget;
    private static final AtomicBoolean serviceHealthy = new AtomicBoolean(false);
    private static final AtomicBoolean stayDegradedAfterCommand = new AtomicBoolean(false);
    private static final AtomicBoolean failFirstCommandAttempt = new AtomicBoolean(false);
    private static final AtomicInteger commandCallCounter = new AtomicInteger(0);
    private static final AtomicInteger commandDelayMs = new AtomicInteger(0);
    private static final AtomicInteger currentReplicas = new AtomicInteger(1);
    private static final AtomicInteger testEpoch = new AtomicInteger(0);

    static {
        try {
            mockTarget = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockTarget.setExecutor(Executors.newCachedThreadPool());

            mockTarget.createContext("/components/", ex -> {
                boolean ok = serviceHealthy.get();
                respond(ex, ok ? 200 : 503, ok ? "{\"status\":\"HEALTHY\"}" : "{\"status\":\"DEGRADED\"}");
            });
            mockTarget.createContext("/status", ex -> {
                boolean ok = serviceHealthy.get();
                String json = """
                        {
                          "activeFaults": %s,
                          "database": {"usagePercent": %.1f},
                          "worker": {"queueDepth": 0, "replicas": %d},
                          "components": {
                            "payment-service": {"latencyMs": %.1f, "errorRatePct": %.1f},
                            "background-worker": {"latencyMs": 14.0, "errorRatePct": %.1f}
                          }
                        }
                        """.formatted(
                        ok ? "[]" : "[\"payment_timeout\"]",
                        ok ? 10.0 : 95.0,
                        currentReplicas.get(),
                        ok ? 32.0 : 2100.0,
                        ok ? 0.0 : 100.0,
                        ok ? 0.0 : 100.0
                );
                respond(ex, 200, json);
            });
            mockTarget.createContext("/remediation/execute", ex -> {
                int myEpoch = testEpoch.get();
                int delay = commandDelayMs.get();
                if (delay > 0) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (myEpoch != testEpoch.get()) {
                    respond(ex, 503, "{\"error\":\"Stale test epoch aborted\"}");
                    return;
                }
                int callNum = commandCallCounter.incrementAndGet();
                if (failFirstCommandAttempt.get() && callNum == 1) {
                    respond(ex, 503, "{\"error\":\"Transient handler 503\"}");
                    return;
                }
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int prevRep = currentReplicas.get();
                if (body.contains("SCALE_DEMO_WORKER")) {
                    int target = body.contains("targetReplicas\":4") ? 4 : 1;
                    currentReplicas.set(target);
                    if (!stayDegradedAfterCommand.get()) serviceHealthy.set(true);
                    respond(ex, 200, """
                            {"commandSucceeded":true,"action":"SCALE_DEMO_WORKER","message":"Scaled %d -> %d","rollbackState":{"targetReplicas":%d}}
                            """.formatted(prevRep, target, prevRep));
                    return;
                }
                if (!stayDegradedAfterCommand.get()) {
                    serviceHealthy.set(true);
                }
                respond(ex, 200, """
                        {"commandSucceeded":true,"action":"OK","message":"Handler executed","rollbackState":{}}
                        """);
            });

            mockTarget.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @AfterAll
    static void stopMock() {
        mockTarget.stop(0);
    }

    @BeforeEach
    void resetTarget() {
        testEpoch.incrementAndGet();
        serviceHealthy.set(false);
        stayDegradedAfterCommand.set(false);
        failFirstCommandAttempt.set(false);
        commandCallCounter.set(0);
        commandDelayMs.set(0);
        currentReplicas.set(1);
    }

    @LocalServerPort
    private int port;

    private String targetUrl() {
        return "http://127.0.0.1:" + mockTarget.getAddress().getPort();
    }

    private RestClient client(String jwt) {
        RestClient.Builder b = RestClient.builder().baseUrl("http://localhost:" + port);
        if (jwt != null) {
            b.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        }
        return b.build();
    }

    private AuthResponse registerOrg(String tag) {
        return client(null).post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("RemOrg-" + tag, "Owner " + tag, "rem-" + tag + "@liveops.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
    }

    @Test
    void permissionGuardsSchemaValidationRetryAndRecoveryVerification() throws Exception {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        AuthResponse otherOrg = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient ownerApi = client(owner.token());

        // Invite ENGINEER & VIEWER members
        ownerApi.post().uri("/api/v1/organizations/current/members")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Eli Eng", "rem-eng@liveops.io", "Password123!", Role.ENGINEER))
                .retrieve().body(UserView.class);
        ownerApi.post().uri("/api/v1/organizations/current/members")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Vera Viewer", "rem-view@liveops.io", "Password123!", Role.VIEWER))
                .retrieve().body(UserView.class);

        RestClient engApi = client(client(null).post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("rem-eng@liveops.io", "Password123!"))
                .retrieve().body(AuthResponse.class).token());
        RestClient viewerApi = client(client(null).post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("rem-view@liveops.io", "Password123!"))
                .retrieve().body(AuthResponse.class).token());

        ApplicationView prodApp = ownerApi.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Prod", "PRODUCTION", null, null))
                .retrieve().body(ApplicationView.class);
        ApplicationView stagingApp = ownerApi.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Staging", "STAGING", null, null))
                .retrieve().body(ApplicationView.class);

        ServiceView prodSvc = ownerApi.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest("prod-pay", targetUrl() + "/components/payment-service/health", 60, 2, null, null, prodApp.id()))
                .retrieve().body(ServiceView.class);
        ServiceView stagingSvc = ownerApi.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest("payment-service", targetUrl() + "/components/payment-service/health", 60, 2, null, null, stagingApp.id()))
                .retrieve().body(ServiceView.class);

        IncidentView incident = ownerApi.post().uri("/api/incidents")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(stagingSvc.id(), "Payment timeout outage", "504 storm", IncidentSeverity.CRITICAL, null))
                .retrieve().body(IncidentView.class);

        // 1. Schema validation blocks out-of-bounds scale replicas (>10)
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                engApi.post().uri("/api/v1/remediation/executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RequestRemediationRequest(null, null, stagingSvc.id(), RemediationActionType.SCALE_DEMO_WORKER, "background-worker", targetUrl(), Map.of("targetReplicas", 99), null, 30, 1, false))
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        // 2. Production safeguard blocks risky action without explicit isolated override
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                ownerApi.post().uri("/api/v1/remediation/executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RequestRemediationRequest(null, null, prodSvc.id(), RemediationActionType.RESTART_DEMO_SERVICE, "payment-service", null, Map.of(), null, 30, 1, false))
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        // 3. VIEWER cannot request (403); ENGINEER request enters PENDING_APPROVAL and cannot self-approve or execute unapproved
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                viewerApi.post().uri("/api/v1/remediation/executions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RequestRemediationRequest(null, incident.id(), stagingSvc.id(), RemediationActionType.RESTART_DEMO_SERVICE, "payment-service", targetUrl(), Map.of(), null, 30, 1, true))
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        RemediationExecutionView pending = engApi.post().uri("/api/v1/remediation/executions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RequestRemediationRequest(null, incident.id(), stagingSvc.id(), RemediationActionType.RESTART_DEMO_SERVICE, "payment-service", targetUrl(), Map.of("drainSeconds", 0), null, 30, 1, true))
                .retrieve().body(RemediationExecutionView.class);
        assertEquals(RemediationStatus.PENDING_APPROVAL, pending.status());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                engApi.post().uri("/api/v1/remediation/executions/" + pending.id() + "/approve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new RemediationApprovalRequest("Trying to self-approve", true))
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(HttpClientErrorException.class, () ->
                engApi.post().uri("/api/v1/remediation/executions/" + pending.id() + "/execute")
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        // Cross-tenant isolation check
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                client(otherOrg.token()).get().uri("/api/v1/remediation/executions/" + pending.id())
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        // 4. OWNER approves & runs; first HTTP attempt fails (503) -> safe retry succeeds on attempt 2 -> health STILL degraded fails verification!
        failFirstCommandAttempt.set(true);
        stayDegradedAfterCommand.set(true);
        ownerApi.post().uri("/api/v1/remediation/executions/" + pending.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RemediationApprovalRequest("Approved for retry+verification check", true))
                .retrieve().body(RemediationExecutionView.class);

        RemediationExecutionView unrecovered = waitForTerminal(ownerApi, pending.id(), 10000);
        assertEquals(RemediationStatus.FAILED, unrecovered.status());
        assertEquals(2, unrecovered.attemptCount());
        assertTrue(unrecovered.commandSucceeded(), "Handler returned 200 OK on retry");
        assertFalse(unrecovered.recoveryVerified(), "Actual service health remained 503 so recoveryVerified must be false");

        // 5. Real recovery + Rollback check with SCALE_DEMO_WORKER (1 -> 4 -> rollback to 1)
        resetTarget();
        serviceHealthy.set(false);
        RemediationExecutionView scaleReq = ownerApi.post().uri("/api/v1/remediation/executions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RequestRemediationRequest(null, incident.id(), stagingSvc.id(), RemediationActionType.SCALE_DEMO_WORKER, "background-worker", targetUrl(), Map.of("targetReplicas", 4), null, 30, 1, false))
                .retrieve().body(RemediationExecutionView.class);

        ownerApi.post().uri("/api/v1/remediation/executions/" + scaleReq.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RemediationApprovalRequest("Scale worker", true))
                .retrieve().body(RemediationExecutionView.class);

        RemediationExecutionView scaled = waitForTerminal(ownerApi, scaleReq.id(), 10000);
        assertEquals(RemediationStatus.COMPLETED, scaled.status());
        assertTrue(scaled.commandSucceeded());
        assertTrue(scaled.recoveryVerified());
        assertEquals(4, currentReplicas.get());
        assertFalse(scaled.beforeHealth().healthy());
        assertTrue(scaled.afterHealth().healthy());

        // Verify rollback restores replica count 4 -> 1
        RemediationExecutionView rolledBack = ownerApi.post()
                .uri("/api/v1/remediation/executions/" + scaled.id() + "/rollback")
                .retrieve().body(RemediationExecutionView.class);
        assertEquals(RemediationStatus.ROLLED_BACK, rolledBack.status());
        assertTrue(rolledBack.rollbackExecuted());
        assertEquals(1, currentReplicas.get());

        // Verify stats and incident event timeline recorded remediation
        RemediationStatsSummaryView stats = ownerApi.get().uri("/api/v1/remediation/stats")
                .retrieve().body(RemediationStatsSummaryView.class);
        assertTrue(stats.totalExecutions() >= 2);
        List<IncidentEventView> incEvents = ownerApi.get().uri("/api/incidents/" + incident.id() + "/events")
                .retrieve().body(new ParameterizedTypeReference<>() {});
        assertTrue(incEvents.stream().anyMatch(ev -> ev.message().contains("Safe Remediation")));
    }

    @Test
    void concurrentExecutionLockTimeoutAndCancellationEnforced() throws Exception {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient api = client(owner.token());

        ApplicationView app = api.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Concurrency", "SANDBOX", null, null))
                .retrieve().body(ApplicationView.class);
        ServiceView svc = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest("order-svc", targetUrl() + "/components/order-service/health", 60, 2, null, null, app.id()))
                .retrieve().body(ServiceView.class);

        // Make handler block for 3s to test concurrent lock + cancellation
        commandDelayMs.set(3000);

        RemediationExecutionView run1 = api.post().uri("/api/v1/remediation/executions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RequestRemediationRequest(null, null, svc.id(), RemediationActionType.DIAGNOSTIC_HEALTH_CHECK, "order-service", targetUrl(), Map.of(), null, 30, 0, true))
                .retrieve().body(RemediationExecutionView.class);

        RemediationExecutionView run2 = api.post().uri("/api/v1/remediation/executions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RequestRemediationRequest(null, null, svc.id(), RemediationActionType.DIAGNOSTIC_HEALTH_CHECK, "order-service", targetUrl(), Map.of(), null, 30, 0, false))
                .retrieve().body(RemediationExecutionView.class);

        // Concurrent lock: cannot run run2 on same service while run1 is RUNNING -> 409 Conflict
        assertEquals(HttpStatus.CONFLICT, assertThrows(HttpClientErrorException.class, () ->
                api.post().uri("/api/v1/remediation/executions/" + run2.id() + "/execute")
                        .retrieve().body(RemediationExecutionView.class)).getStatusCode());

        // Cancel run1 -> transitions to CANCELLED
        api.post().uri("/api/v1/remediation/executions/" + run1.id() + "/cancel")
                .retrieve().body(RemediationExecutionView.class);
        RemediationExecutionView cancelled = waitForTerminal(api, run1.id(), 8000);
        assertEquals(RemediationStatus.CANCELLED, cancelled.status());

        // Timeout test: handler sleeps 8s while timeoutSeconds=5 -> TIMED_OUT
        commandDelayMs.set(8000);
        RemediationExecutionView timeoutRun = api.post().uri("/api/v1/remediation/executions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RequestRemediationRequest(null, null, svc.id(), RemediationActionType.DIAGNOSTIC_HEALTH_CHECK, "order-service", targetUrl(), Map.of(), null, 5, 0, true))
                .retrieve().body(RemediationExecutionView.class);

        RemediationExecutionView timedOut = waitForTerminal(api, timeoutRun.id(), 10000);
        assertEquals(RemediationStatus.TIMED_OUT, timedOut.status());
    }

    private RemediationExecutionView waitForTerminal(RestClient api, UUID executionId, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        RemediationExecutionView latest = null;
        while (System.currentTimeMillis() < deadline) {
            latest = api.get().uri("/api/v1/remediation/executions/" + executionId)
                    .retrieve().body(RemediationExecutionView.class);
            if (latest != null && latest.status() != RemediationStatus.RUNNING) {
                return latest;
            }
            Thread.sleep(200);
        }
        return latest;
    }
}
