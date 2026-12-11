package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.ExperimentOutcome;
import com.liveops.modules.experiments.ExperimentStatus;
import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.modules.experiments.ScenarioStatus;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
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
class RegressionPreventionIntegrationTest {

    private static final HttpServer mockShopFlow;
    private static final AtomicBoolean paymentTimeout = new AtomicBoolean(false);
    private static final AtomicBoolean dbExhaustion = new AtomicBoolean(false);
    private static final AtomicBoolean queueBacklog = new AtomicBoolean(false);
    private static final AtomicInteger latencyMs = new AtomicInteger(0);
    private static final AtomicInteger http500Active = new AtomicInteger(0);
    private static final AtomicInteger queueDepth = new AtomicInteger(1);
    private static final AtomicInteger resetCalls = new AtomicInteger(0);

    static {
        try {
            mockShopFlow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockShopFlow.setExecutor(Executors.newCachedThreadPool());
            mockShopFlow.createContext("/components/", ex -> {
                boolean degraded = paymentTimeout.get() || dbExhaustion.get() || http500Active.get() > 0 || queueBacklog.get();
                respond(ex, degraded ? 503 : 200, degraded ? "{\"status\":\"DEGRADED\"}" : "{\"status\":\"HEALTHY\"}");
            });
            mockShopFlow.createContext("/status", ex -> {
                String faults = anyFaultActive() ? "[\"active_fault\"]" : "[]";
                double poolPct = dbExhaustion.get() ? 100.0 : 10.0;
                double err = (paymentTimeout.get() || dbExhaustion.get() || http500Active.get() > 0) ? 100.0 : 0.0;
                double lat = latencyMs.get() > 0 ? latencyMs.get() : (paymentTimeout.get() ? 1900.0 : (queueBacklog.get() ? 1200.0 : 32.0));
                String json = """
                        {
                          "activeFaults": %s,
                          "database": {"usagePercent": %.1f},
                          "worker": {"queueDepth": %d},
                          "components": {
                            "payment-service": {"latencyMs": %.1f, "errorRatePct": %.1f},
                            "order-service": {"latencyMs": %.1f, "errorRatePct": %.1f},
                            "database": {"latencyMs": %.1f, "errorRatePct": %.1f},
                            "background-worker": {"latencyMs": %.1f, "errorRatePct": 0.0}
                          }
                        }
                        """.formatted(faults, poolPct, queueDepth.get(), lat, err, lat, err, lat, err, lat);
                respond(ex, 200, json);
            });
            mockShopFlow.createContext("/payments/charge", ex -> handleProbe(ex));
            mockShopFlow.createContext("/orders", ex -> handleProbe(ex));
            mockShopFlow.createContext("/faults/inject", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (body.contains("payment_timeout")) paymentTimeout.set(true);
                if (body.contains("db_pool_exhaustion")) dbExhaustion.set(true);
                if (body.contains("queue_backlog")) {
                    queueBacklog.set(true);
                    queueDepth.addAndGet(15);
                }
                if (body.contains("http_500_rate")) http500Active.set(1);
                if (body.contains("latency_ms")) latencyMs.set(650);
                respond(ex, 200, "{\"activeFaults\":[\"injected\"]}");
            });
            mockShopFlow.createContext("/faults/reset", ex -> {
                clearAllFaults();
                resetCalls.incrementAndGet();
                respond(ex, 200, "{\"cleared\":[\"reset\"],\"activeFaults\":[]}");
            });
            mockShopFlow.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handleProbe(HttpExchange ex) throws IOException {
        if (latencyMs.get() > 0) {
            try {
                Thread.sleep(Math.min(400, latencyMs.get()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (queueBacklog.get()) {
            queueDepth.addAndGet(2);
        }
        if (dbExhaustion.get()) {
            respond(ex, 503, "{\"error\":\"DB pool exhausted\"}");
        } else if (paymentTimeout.get()) {
            respond(ex, 504, "{\"error\":\"Payment gateway timeout\"}");
        } else if (http500Active.get() > 0) {
            respond(ex, 500, "{\"error\":\"Injected HTTP 500\"}");
        } else {
            respond(ex, 201, "{\"status\":\"CONFIRMED\"}");
        }
    }

    private static boolean anyFaultActive() {
        return paymentTimeout.get() || dbExhaustion.get() || queueBacklog.get()
                || http500Active.get() > 0 || latencyMs.get() > 0;
    }

    private static void clearAllFaults() {
        paymentTimeout.set(false);
        dbExhaustion.set(false);
        queueBacklog.set(false);
        latencyMs.set(0);
        http500Active.set(0);
        queueDepth.set(1);
    }

    private static void respond(HttpExchange ex, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @AfterAll
    static void stopMockServer() {
        mockShopFlow.stop(0);
    }

    @BeforeEach
    void resetState() {
        clearAllFaults();
        resetCalls.set(0);
    }

    @LocalServerPort
    private int port;

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private String shopFlowBaseUrl() {
        return "http://127.0.0.1:" + mockShopFlow.getAddress().getPort();
    }

    private RestClient client(String jwt) {
        RestClient.Builder b = RestClient.builder().baseUrl(baseUrl());
        if (jwt != null) {
            b.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        }
        return b.build();
    }

    private AuthResponse registerOrg(String suffix) {
        return client(null).post()
                .uri("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(
                        "RegOrg-" + suffix,
                        "Owner " + suffix,
                        "reg-" + suffix + "@liveops.io",
                        "Password123!"
                ))
                .retrieve()
                .body(AuthResponse.class);
    }

    @Test
    void safetyGuardsBlockOpenIncidentsProductionTargetsAndUnapprovedRuns() {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient api = client(owner.token());

        ApplicationView prodApp = api.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Prod", "PRODUCTION", null, null))
                .retrieve()
                .body(ApplicationView.class);

        ServiceView prodService = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "payment-service",
                        shopFlowBaseUrl() + "/components/payment-service/health",
                        60,
                        2,
                        null,
                        null,
                        prodApp.id()
                ))
                .retrieve()
                .body(ServiceView.class);

        IncidentView openIncident = api.post().uri("/api/incidents")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(
                        prodService.id(),
                        "Payment gateway timeout storm",
                        "504 timeouts after retries",
                        IncidentSeverity.CRITICAL,
                        null
                ))
                .retrieve()
                .body(IncidentView.class);

        // 1. Cannot generate from non-RESOLVED incident
        HttpClientErrorException openEx = assertThrows(HttpClientErrorException.class, () ->
                api.post().uri("/api/v1/regression/incidents/" + openIncident.id() + "/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new GenerateScenarioRequest("STAGING", null, null))
                        .retrieve()
                        .body(FailureScenarioView.class));
        assertEquals(HttpStatus.BAD_REQUEST, openEx.getStatusCode());

        // 2. Resolve incident -> generating targeting PRODUCTION explicitly is blocked
        api.post().uri("/api/incidents/" + openIncident.id() + "/resolve").retrieve().body(IncidentView.class);
        HttpClientErrorException prodEnvEx = assertThrows(HttpClientErrorException.class, () ->
                api.post().uri("/api/v1/regression/incidents/" + openIncident.id() + "/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new GenerateScenarioRequest("PRODUCTION", null, null))
                        .retrieve()
                        .body(FailureScenarioView.class));
        assertEquals(HttpStatus.BAD_REQUEST, prodEnvEx.getStatusCode());

        // 3. Generate safe STAGING candidate -> cannot execute before approval
        FailureScenarioView candidate = api.post().uri("/api/v1/regression/incidents/" + openIncident.id() + "/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new GenerateScenarioRequest("STAGING", null, null))
                .retrieve()
                .body(FailureScenarioView.class);
        assertEquals(ScenarioStatus.CANDIDATE, candidate.status());

        HttpClientErrorException unapprovedEx = assertThrows(HttpClientErrorException.class, () ->
                api.post().uri("/api/v1/regression/scenarios/" + candidate.id() + "/execute")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new ExecuteScenarioRequest(null, null))
                        .retrieve()
                        .body(ExperimentExecutionView.class));
        assertEquals(HttpStatus.BAD_REQUEST, unapprovedEx.getStatusCode());

        // 4. Approve scenario -> executing without isolated override URL against PRODUCTION-owned app is blocked!
        api.post().uri("/api/v1/regression/scenarios/" + candidate.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApproveScenarioRequest("Reviewed parameters"))
                .retrieve()
                .body(FailureScenarioView.class);

        HttpClientErrorException prodTargetEx = assertThrows(HttpClientErrorException.class, () ->
                api.post().uri("/api/v1/regression/scenarios/" + candidate.id() + "/execute")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new ExecuteScenarioRequest(null, null))
                        .retrieve()
                        .body(ExperimentExecutionView.class));
        assertEquals(HttpStatus.BAD_REQUEST, prodTargetEx.getStatusCode());
    }

    @Test
    void endToEndResolvedIncidentToVerifiedRegressionAndCloneReuse() throws Exception {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient api = client(owner.token());

        ApplicationView stagingApp = api.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Staging", "STAGING", null, null))
                .retrieve()
                .body(ApplicationView.class);

        ServiceView paymentService = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "payment-service",
                        shopFlowBaseUrl() + "/components/payment-service/health",
                        60,
                        2,
                        null,
                        null,
                        stagingApp.id()
                ))
                .retrieve()
                .body(ServiceView.class);

        IncidentView incident = api.post().uri("/api/incidents")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(
                        paymentService.id(),
                        "Payment gateway timeout caused 504 errors",
                        "Gateway retries saturated worker connections",
                        IncidentSeverity.CRITICAL,
                        null
                ))
                .retrieve()
                .body(IncidentView.class);
        api.post().uri("/api/incidents/" + incident.id() + "/resolve").retrieve().body(IncidentView.class);

        // Generate candidate scenario v1
        FailureScenarioView v1 = api.post().uri("/api/v1/regression/incidents/" + incident.id() + "/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new GenerateScenarioRequest("STAGING", null, null))
                .retrieve()
                .body(FailureScenarioView.class);
        assertEquals(ScenarioStatus.CANDIDATE, v1.status());
        assertEquals(ExperimentFailureType.PAYMENT_TIMEOUT, v1.failureType());
        assertEquals(1, v1.latestVersion());
        assertNull(v1.verifiedVersion());
        assertNotNull(v1.currentVersion().cleanupProcedure());

        // Engineer edits scenario -> creates immutable version v2
        FailureScenarioView v2 = api.put().uri("/api/v1/regression/scenarios/" + v1.id())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateScenarioRequest(
                        "Verified Payment Timeout Guard",
                        "Reproduces payment gateway 504 timeout and checks post-reset recovery",
                        ExperimentFailureType.PAYMENT_TIMEOUT,
                        "STAGING",
                        null,
                        new FaultParametersSpec(null, null, true, null, null, 1, 3, "payment-service"),
                        "payment-service reports 503/504 errors during gateway fault",
                        "payment-service returns HTTP 200 healthy within 3s after fault reset",
                        null,
                        25,
                        "Reset payment_timeout=false via /faults/reset",
                        null,
                        "Tightened duration & probe window"
                ))
                .retrieve()
                .body(FailureScenarioView.class);
        assertEquals(2, v2.latestVersion());
        assertEquals(2, v2.versions().size());

        // Approve v2 and execute isolated experiment
        api.post().uri("/api/v1/regression/scenarios/" + v2.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApproveScenarioRequest("Safe for staging execution"))
                .retrieve()
                .body(FailureScenarioView.class);

        ExperimentExecutionView started = api.post().uri("/api/v1/regression/scenarios/" + v2.id() + "/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ExecuteScenarioRequest(2, shopFlowBaseUrl()))
                .retrieve()
                .body(ExperimentExecutionView.class);
        assertNotNull(started.id());

        ExperimentExecutionView completed = waitForTerminalExecution(api, started.id(), 12000);
        assertEquals(ExperimentStatus.COMPLETED, completed.status());
        assertEquals(ExperimentOutcome.PASSED, completed.outcome());
        assertTrue(completed.failureReproduced());
        assertTrue(completed.cleanupVerified());
        assertTrue(completed.recoveryVerified());
        assertTrue(resetCalls.get() >= 1);
        assertNotNull(completed.beforeMetrics());
        assertNotNull(completed.duringMetrics());
        assertNotNull(completed.afterMetrics());
        assertTrue(completed.beforeMetrics().healthy());
        assertFalse(completed.duringMetrics().healthy());
        assertTrue(completed.afterMetrics().healthy());

        // Verified regression suite now contains scenario marked VERIFIED v2
        List<FailureScenarioView> verifiedSuite = api.get()
                .uri("/api/v1/regression/scenarios?verifiedOnly=true")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        assertEquals(1, verifiedSuite.size());
        assertEquals(ScenarioStatus.VERIFIED, verifiedSuite.get(0).status());
        assertEquals(2, verifiedSuite.get(0).verifiedVersion());

        // Clone scenario for reuse
        FailureScenarioView cloned = api.post().uri("/api/v1/regression/scenarios/" + v2.id() + "/clone")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CloneScenarioRequest(paymentService.id(), "SANDBOX", "Cloned Payment Timeout Check"))
                .retrieve()
                .body(FailureScenarioView.class);
        assertEquals(v2.id(), cloned.clonedFromScenarioId());
        assertEquals(ScenarioStatus.CANDIDATE, cloned.status());

        FailureScenarioView refreshedSource = api.get()
                .uri("/api/v1/regression/scenarios/" + v2.id())
                .retrieve()
                .body(FailureScenarioView.class);
        assertEquals(1, refreshedSource.reuseCount());
    }

    @Test
    void cancellationAndStrictTimeoutGuaranteeCleanupAndTenantIsolation() throws Exception {
        AuthResponse orgA = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        AuthResponse orgB = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient apiA = client(orgA.token());
        RestClient apiB = client(orgB.token());

        ApplicationView app = apiA.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Sandbox", "SANDBOX", null, null))
                .retrieve()
                .body(ApplicationView.class);

        ServiceView orderService = apiA.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "order-service",
                        shopFlowBaseUrl() + "/components/order-service/health",
                        60,
                        2,
                        null,
                        null,
                        app.id()
                ))
                .retrieve()
                .body(ServiceView.class);

        // Long-running latency scenario to test cancellation + guaranteed cleanup
        FailureScenarioView cancelScenario = apiA.post().uri("/api/v1/regression/scenarios")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateScenarioRequest(
                        orderService.id(),
                        null,
                        "Long Latency Cancel Test",
                        "Tests mid-run cancellation cleanup",
                        ExperimentFailureType.SERVICE_LATENCY,
                        "SANDBOX",
                        null,
                        new FaultParametersSpec(650, null, null, null, null, 20, 4, "order-service"),
                        "Latency spikes above 500ms",
                        "Latency resets to baseline",
                        null,
                        60,
                        "Reset latency_ms=0",
                        null
                ))
                .retrieve()
                .body(FailureScenarioView.class);
        apiA.post().uri("/api/v1/regression/scenarios/" + cancelScenario.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApproveScenarioRequest("Approved cancel test"))
                .retrieve()
                .body(FailureScenarioView.class);

        // Tenant B cannot view or approve Tenant A scenario
        HttpClientErrorException crossTenantEx = assertThrows(HttpClientErrorException.class, () ->
                apiB.get().uri("/api/v1/regression/scenarios/" + cancelScenario.id())
                        .retrieve()
                        .body(FailureScenarioView.class));
        assertEquals(HttpStatus.NOT_FOUND, crossTenantEx.getStatusCode());

        // VIEWER role in Org A can read scenarios but gets 403 on approve/execute/clone
        apiA.post().uri("/api/v1/organizations/current/members")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Reg Viewer", "reg-viewer@liveops.io", "Password123!", Role.VIEWER))
                .retrieve()
                .body(UserView.class);
        AuthResponse viewerAuth = client(null).post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("reg-viewer@liveops.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        RestClient viewerApi = client(viewerAuth.token());
        assertNotNull(viewerApi.get().uri("/api/v1/regression/scenarios/" + cancelScenario.id())
                .retrieve().body(FailureScenarioView.class));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                viewerApi.post().uri("/api/v1/regression/scenarios/" + cancelScenario.id() + "/execute")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new ExecuteScenarioRequest(1, shopFlowBaseUrl()))
                        .retrieve()
                        .body(ExperimentExecutionView.class)).getStatusCode());

        ExperimentExecutionView running = apiA.post().uri("/api/v1/regression/scenarios/" + cancelScenario.id() + "/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ExecuteScenarioRequest(1, shopFlowBaseUrl()))
                .retrieve()
                .body(ExperimentExecutionView.class);

        Thread.sleep(600);
        apiA.post().uri("/api/v1/regression/executions/" + running.id() + "/cancel")
                .retrieve()
                .body(ExperimentExecutionView.class);

        ExperimentExecutionView cancelled = waitForTerminalExecution(apiA, running.id(), 8000);
        assertEquals(ExperimentStatus.CANCELLED, cancelled.status());
        assertEquals(ExperimentOutcome.CANCELLED, cancelled.outcome());
        assertTrue(cancelled.cleanupVerified());
        assertFalse(anyFaultActive(), "Target faults must be cleaned up after cancellation");

        // Strict timeout enforcement (timeout=5s, faultDuration=25s)
        resetCalls.set(0);
        FailureScenarioView timeoutScenario = apiA.post().uri("/api/v1/regression/scenarios")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateScenarioRequest(
                        orderService.id(),
                        null,
                        "Strict Timeout Guard Test",
                        "Verifies hard 5s timeout triggers automatic cleanup",
                        ExperimentFailureType.SERVICE_LATENCY,
                        "SANDBOX",
                        null,
                        new FaultParametersSpec(650, null, null, null, null, 25, 4, "order-service"),
                        "Latency spikes above 500ms",
                        "Latency resets on timeout cleanup",
                        null,
                        5,
                        "Reset latency_ms=0",
                        null
                ))
                .retrieve()
                .body(FailureScenarioView.class);
        apiA.post().uri("/api/v1/regression/scenarios/" + timeoutScenario.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApproveScenarioRequest("Approved timeout test"))
                .retrieve()
                .body(FailureScenarioView.class);

        ExperimentExecutionView timedRun = apiA.post().uri("/api/v1/regression/scenarios/" + timeoutScenario.id() + "/execute")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ExecuteScenarioRequest(1, shopFlowBaseUrl()))
                .retrieve()
                .body(ExperimentExecutionView.class);

        ExperimentExecutionView timedOut = waitForTerminalExecution(apiA, timedRun.id(), 10000);
        assertEquals(ExperimentStatus.TIMED_OUT, timedOut.status());
        assertEquals(ExperimentOutcome.TIMED_OUT, timedOut.outcome());
        assertTrue(timedOut.cleanupVerified());
        assertFalse(anyFaultActive(), "Target faults must be cleaned up after timeout");
    }

    private ExperimentExecutionView waitForTerminalExecution(RestClient api, UUID executionId, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        ExperimentExecutionView latest = null;
        while (System.currentTimeMillis() < deadline) {
            latest = api.get().uri("/api/v1/regression/executions/" + executionId)
                    .retrieve()
                    .body(ExperimentExecutionView.class);
            if (latest != null && latest.status() != ExperimentStatus.RUNNING && latest.status() != ExperimentStatus.PENDING) {
                return latest;
            }
            Thread.sleep(200);
        }
        return latest;
    }
}
