package com.liveops;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.Role;
import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.deployments.*;
import com.liveops.modules.deployments.DeploymentDtos.*;
import com.liveops.modules.experiments.ExperimentFailureType;
import com.liveops.modules.experiments.ExperimentStatus;
import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.modules.experiments.ScenarioStatus;
import com.liveops.service.GitHubIntegrationService;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DeploymentIntelligenceIntegrationTest {

    private static final HttpServer mockGithubAndShopFlow;
    private static final AtomicBoolean simulateIncompleteGithubPerms = new AtomicBoolean(false);
    private static final AtomicBoolean paymentTimeout = new AtomicBoolean(false);
    private static final AtomicBoolean breakCleanupRecovery = new AtomicBoolean(false);

    static {
        try {
            mockGithubAndShopFlow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockGithubAndShopFlow.setExecutor(Executors.newCachedThreadPool());

            // Mock GitHub OAuth token endpoint
            mockGithubAndShopFlow.createContext("/login/oauth/access_token", ex -> {
                respondJson(ex, 200, "{\"access_token\":\"gho_test_token_12345\",\"scope\":\"repo,pull_requests:read\",\"token_type\":\"bearer\"}");
            });

            // Mock GitHub REST repo & PR files endpoints
            mockGithubAndShopFlow.createContext("/repos/", ex -> {
                String path = ex.getRequestURI().getPath();
                if (simulateIncompleteGithubPerms.get()) {
                    if (path.contains("/pulls/") || path.contains("/commits/")) {
                        respondJson(ex, 403, "{\"message\":\"Resource not accessible by integration\"}");
                        return;
                    }
                    ex.getResponseHeaders().set("X-OAuth-Scopes", "user:email");
                    respondJson(ex, 200, "{\"full_name\":\"acme/payments\"}");
                    return;
                }
                ex.getResponseHeaders().set("X-OAuth-Scopes", "repo,pull_requests:read");
                if (path.contains("/pulls/")) {
                    respondJson(ex, 200, """
                            [
                              {"filename": "services/payment/retry-policy.yml"},
                              {"filename": "services/payment/hikari-pool-config.properties"}
                            ]
                            """);
                } else {
                    respondJson(ex, 200, "{\"full_name\":\"acme/payments\",\"default_branch\":\"main\"}");
                }
            });

            // Mock isolated staging ShopFlow endpoints
            mockGithubAndShopFlow.createContext("/components/", ex -> {
                boolean degraded = paymentTimeout.get() || breakCleanupRecovery.get();
                respondJson(ex, degraded ? 503 : 200, degraded ? "{\"status\":\"DEGRADED\"}" : "{\"status\":\"HEALTHY\"}");
            });
            mockGithubAndShopFlow.createContext("/status", ex -> {
                boolean degraded = paymentTimeout.get() || breakCleanupRecovery.get();
                String json = """
                        {
                          "activeFaults": %s,
                          "database": {"usagePercent": 15.0},
                          "worker": {"queueDepth": 0},
                          "components": {
                            "payment-service": {"latencyMs": %.1f, "errorRatePct": %.1f},
                            "order-service": {"latencyMs": %.1f, "errorRatePct": %.1f}
                          }
                        }
                        """.formatted(
                        degraded ? "[\"payment_timeout\"]" : "[]",
                        degraded ? 2100.0 : 35.0,
                        degraded ? 100.0 : 0.0,
                        degraded ? 2100.0 : 30.0,
                        degraded ? 100.0 : 0.0
                );
                respondJson(ex, 200, json);
            });
            mockGithubAndShopFlow.createContext("/payments/charge", ex -> {
                boolean degraded = paymentTimeout.get() || breakCleanupRecovery.get();
                respondJson(ex, degraded ? 504 : 201, degraded ? "{\"error\":\"gateway timeout\"}" : "{\"status\":\"CONFIRMED\"}");
            });
            mockGithubAndShopFlow.createContext("/faults/inject", ex -> {
                paymentTimeout.set(true);
                respondJson(ex, 200, "{\"activeFaults\":[\"payment_timeout\"]}");
            });
            mockGithubAndShopFlow.createContext("/faults/reset", ex -> {
                paymentTimeout.set(false);
                if (breakCleanupRecovery.get()) {
                    respondJson(ex, 500, "{\"error\":\"stuck recovery failure\"}");
                } else {
                    respondJson(ex, 200, "{\"cleared\":[\"payment_timeout\"],\"activeFaults\":[]}");
                }
            });

            mockGithubAndShopFlow.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + mockGithubAndShopFlow.getAddress().getPort();
        registry.add("liveops.github.api-base-url", () -> base);
        registry.add("liveops.github.oauth-token-url", () -> base + "/login/oauth/access_token");
        registry.add("liveops.github.oauth-client-id", () -> "test-gh-client");
        registry.add("liveops.github.oauth-client-secret", () -> "test-gh-secret");
    }

    @AfterAll
    static void stopMockServer() {
        mockGithubAndShopFlow.stop(0);
    }

    @BeforeEach
    void resetFlags() {
        simulateIncompleteGithubPerms.set(false);
        paymentTimeout.set(false);
        breakCleanupRecovery.set(false);
    }

    @LocalServerPort
    private int port;

    private String mockBaseUrl() {
        return "http://127.0.0.1:" + mockGithubAndShopFlow.getAddress().getPort();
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
                .body(new RegisterRequest(
                        "DeployOrg-" + tag,
                        "Owner " + tag,
                        "deploy-" + tag + "@liveops.io",
                        "Password123!"
                ))
                .retrieve()
                .body(AuthResponse.class);
    }

    private static void respondJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Test
    void webhookSecurityDuplicateDeliveryIncompletePermsAndMissingHistory() {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient api = client(owner.token());

        ServiceView svc = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "orders-service",
                        mockBaseUrl() + "/components/order-service/health",
                        60,
                        2,
                        "acme/orders",
                        "gh-webhook-secret"
                ))
                .retrieve()
                .body(ServiceView.class);

        String prPayload = """
                {
                  "action": "opened",
                  "repository": { "full_name": "acme/orders" },
                  "pull_request": {
                    "number": 77,
                    "title": "Tune order service config",
                    "html_url": "https://github.com/acme/orders/pull/77",
                    "user": { "login": "dev1" },
                    "head": { "sha": "deadbeef77" },
                    "changed_files_list": ["services/orders/config.yaml"]
                  }
                }
                """;

        // Service with NO webhook secret rejects unauthenticated external GitHub webhook calls -> 403 Forbidden
        ServiceView noSecretSvc = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "no-secret-service",
                        mockBaseUrl() + "/components/order-service/health",
                        60,
                        2,
                        "acme/no-secret",
                        null
                ))
                .retrieve()
                .body(ServiceView.class);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                client(null).post().uri("/api/v1/webhooks/github/" + noSecretSvc.serviceKey())
                        .header("X-GitHub-Event", "push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"ref\":\"refs/heads/main\",\"repository\":{\"full_name\":\"acme/no-secret\"}}")
                        .retrieve()
                        .toBodilessEntity()).getStatusCode());

        // 1. Invalid HMAC signature -> 403 Forbidden
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                client(null).post().uri("/api/v1/webhooks/github/" + svc.serviceKey())
                        .header("X-GitHub-Event", "pull_request")
                        .header("X-GitHub-Delivery", "deliv-101")
                        .header("X-Hub-Signature-256", "sha256=badbadbad")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(prPayload)
                        .retrieve()
                        .body(GitHubWebhookIngestResult.class)).getStatusCode());

        // 2. Valid HMAC signature -> processed, WARNING on missing historical data & no experiment executed!
        String sig = GitHubIntegrationService.computeHmacSha256("gh-webhook-secret", prPayload);
        GitHubWebhookIngestResult first = client(null).post()
                .uri("/api/v1/webhooks/github/" + svc.serviceKey())
                .header("X-GitHub-Event", "pull_request")
                .header("X-GitHub-Delivery", "deliv-101")
                .header("X-Hub-Signature-256", sig)
                .contentType(MediaType.APPLICATION_JSON)
                .body(prPayload)
                .retrieve()
                .body(GitHubWebhookIngestResult.class);
        assertNotNull(first);
        assertFalse(first.duplicateDelivery());
        assertNotNull(first.assessment());
        assertEquals(DeploymentDecision.WARNING, first.assessment().decision());
        assertTrue(first.assessment().missingHistoricalData());
        assertFalse(first.assessment().experimentsActuallyExecuted());
        assertTrue(first.assessment().evidenceExplanation().contains("No regression experiment was executed"));

        // 3. Duplicate webhook delivery with same X-GitHub-Delivery -> idempotently deduplicated
        GitHubWebhookIngestResult dup = client(null).post()
                .uri("/api/v1/webhooks/github/" + svc.serviceKey())
                .header("X-GitHub-Event", "pull_request")
                .header("X-GitHub-Delivery", "deliv-101")
                .header("X-Hub-Signature-256", sig)
                .contentType(MediaType.APPLICATION_JSON)
                .body(prPayload)
                .retrieve()
                .body(GitHubWebhookIngestResult.class);
        assertNotNull(dup);
        assertTrue(dup.duplicateDelivery());
        assertNull(dup.assessment());

        List<DeploymentAssessmentView> list = api.get().uri("/api/v1/deployments")
                .retrieve().body(new ParameterizedTypeReference<>() {});
        assertEquals(1, list.size(), "Duplicate webhook must not create duplicate assessment rows");

        // 4. Incomplete GitHub permissions detected when token only has user:email & PR files endpoint returns 403
        simulateIncompleteGithubPerms.set(true);
        GitHubConnectionView limitedConn = api.post().uri("/api/v1/github/connections")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new GitHubConnectionRequest(
                        svc.id(),
                        "acme/orders",
                        GitHubAuthMode.OAUTH_APP,
                        "client-1",
                        null,
                        "gho_limited_token",
                        "gh-webhook-secret",
                        "user:email",
                        "main"
                ))
                .retrieve()
                .body(GitHubConnectionView.class);
        GitHubConnectionView verifiedLimited = api.post()
                .uri("/api/v1/github/connections/" + limitedConn.id() + "/verify")
                .retrieve()
                .body(GitHubConnectionView.class);
        assertEquals(GitHubPermissionStatus.INCOMPLETE_PERMISSIONS, verifiedLimited.permissionStatus());

        DeploymentAssessmentView incompleteEval = api.post().uri("/api/v1/deployments/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateDeploymentRequest(
                        svc.id(),
                        "acme/orders",
                        78,
                        null,
                        null,
                        "PULL_REQUEST",
                        "STAGING",
                        List.of(),
                        null
                ))
                .retrieve()
                .body(DeploymentAssessmentView.class);
        assertFalse(incompleteEval.githubPermissionsComplete());
        assertEquals(DeploymentDecision.WARNING, incompleteEval.decision());
    }

    @Test
    void fullPaymentRetryPrFlowOAuthFileFetchStagingExperimentPassAndFailedExperimentBlockPolicy() throws Exception {
        AuthResponse owner = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        AuthResponse otherOrg = registerOrg(UUID.randomUUID().toString().substring(0, 6));
        RestClient api = client(owner.token());

        ApplicationView stagingApp = api.post().uri("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateApplicationRequest("ShopFlow-Staging", "STAGING", null, null))
                .retrieve()
                .body(ApplicationView.class);

        ServiceView paymentSvc = api.post().uri("/api/services")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateServiceRequest(
                        "payment-service",
                        mockBaseUrl() + "/components/payment-service/health",
                        60,
                        2,
                        "acme/payments",
                        "pay-secret",
                        stagingApp.id()
                ))
                .retrieve()
                .body(ServiceView.class);

        // Create historical resolved incident matching prompt example
        IncidentView resolvedIncident = api.post().uri("/api/incidents")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(
                        paymentSvc.id(),
                        "Payment gateway timeout exhausted database connections on retry",
                        "Repeated payment retries saturated Hikari DB pool during gateway timeout",
                        IncidentSeverity.CRITICAL,
                        null
                ))
                .retrieve()
                .body(IncidentView.class);
        api.post().uri("/api/incidents/" + resolvedIncident.id() + "/resolve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ResolveIncidentRequest("Added bounded exponential retry backoff and pool timeout cap"))
                .retrieve()
                .body(IncidentView.class);

        // Generate, approve, and verify PAYMENT_TIMEOUT regression scenario
        FailureScenarioView scenario = api.post().uri("/api/v1/regression/incidents/" + resolvedIncident.id() + "/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new GenerateScenarioRequest("STAGING", ExperimentFailureType.PAYMENT_TIMEOUT, "Payment Gateway Timeout & DB Guard"))
                .retrieve()
                .body(FailureScenarioView.class);
        api.post().uri("/api/v1/regression/scenarios/" + scenario.id() + "/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ApproveScenarioRequest("Verified safe scenario"))
                .retrieve()
                .body(FailureScenarioView.class);

        ExecutionStartHelper: {
            ExperimentExecutionView run = api.post().uri("/api/v1/regression/scenarios/" + scenario.id() + "/execute")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ExecuteScenarioRequest(1, mockBaseUrl()))
                    .retrieve()
                    .body(ExperimentExecutionView.class);
            long deadline = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < deadline) {
                ExperimentExecutionView polled = api.get().uri("/api/v1/regression/executions/" + run.id())
                        .retrieve().body(ExperimentExecutionView.class);
                if (polled != null && polled.status() != ExperimentStatus.RUNNING && polled.status() != ExperimentStatus.PENDING) {
                    assertEquals(ExperimentStatus.COMPLETED, polled.status());
                    break;
                }
                Thread.sleep(200);
            }
        }
        FailureScenarioView verified = api.get().uri("/api/v1/regression/scenarios/" + scenario.id())
                .retrieve().body(FailureScenarioView.class);
        assertEquals(ScenarioStatus.VERIFIED, verified.status());

        // Connect GitHub via OAuth code exchange
        GitHubOAuthAuthorizeView oauthCfg = api.get().uri("/api/v1/github/oauth/config")
                .retrieve().body(GitHubOAuthAuthorizeView.class);
        assertTrue(oauthCfg.oauthConfigured());
        assertNotNull(oauthCfg.authorizeUrl());

        GitHubConnectionView conn = api.post().uri("/api/v1/github/oauth/exchange")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new GitHubOAuthExchangeRequest(
                        paymentSvc.id(),
                        "acme/payments",
                        "oauth-code-xyz",
                        "http://localhost:5173/callback",
                        "pay-secret",
                        "main"
                ))
                .retrieve()
                .body(GitHubConnectionView.class);
        assertEquals(GitHubPermissionStatus.CONNECTED, conn.permissionStatus());
        assertTrue(conn.hasAccessToken());

        // Configure explicit policy with warnThreshold=45, blockThreshold=75
        api.post().uri("/api/v1/deployments/policies")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeploymentPolicyRequest(
                        "Payment Service Strict Gate",
                        paymentSvc.id(),
                        45.0,
                        75.0,
                        true,
                        true,
                        true,
                        true,
                        true,
                        3,
                        true
                ))
                .retrieve()
                .body(DeploymentPolicyView.class);

        // PR #42 fetches files via GitHub API -> finds retry-policy.yml & hikari-pool-config.properties -> matches incident -> runs verified experiment -> PASS!
        DeploymentAssessmentView passAssessment = api.post().uri("/api/v1/deployments/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateDeploymentRequest(
                        paymentSvc.id(),
                        "acme/payments",
                        42,
                        "sha-retry-fix",
                        "v2.1.0-rc1",
                        "PULL_REQUEST",
                        "STAGING",
                        List.of(),
                        mockBaseUrl()
                ))
                .retrieve()
                .body(DeploymentAssessmentView.class);

        assertTrue(passAssessment.githubPermissionsComplete());
        assertTrue(passAssessment.changedFiles().contains("services/payment/retry-policy.yml"));
        assertFalse(passAssessment.configChanges().isEmpty());
        assertFalse(passAssessment.matchedIncidents().isEmpty());
        assertTrue(passAssessment.experimentsActuallyExecuted());
        assertEquals(1, passAssessment.experimentResults().size());
        assertEquals("PASSED", passAssessment.experimentResults().get(0).outcome());
        assertEquals(DeploymentDecision.PASS, passAssessment.decision());

        // Cross-tenant isolation check
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(HttpClientErrorException.class, () ->
                client(otherOrg.token()).get().uri("/api/v1/deployments/" + passAssessment.id())
                        .retrieve().body(DeploymentAssessmentView.class)).getStatusCode());

        // Now simulate a regression where target fails recovery -> policy enforces BLOCK!
        breakCleanupRecovery.set(true);
        DeploymentAssessmentView blockedAssessment = api.post().uri("/api/v1/deployments/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateDeploymentRequest(
                        paymentSvc.id(),
                        "acme/payments",
                        43,
                        "sha-bad-retry",
                        "v2.2.0-rc1",
                        "PULL_REQUEST",
                        "STAGING",
                        List.of("services/payment/retry-policy.yml"),
                        mockBaseUrl()
                ))
                .retrieve()
                .body(DeploymentAssessmentView.class);

        assertTrue(blockedAssessment.experimentsActuallyExecuted());
        assertEquals(DeploymentDecision.BLOCK, blockedAssessment.decision());
        assertNotEquals("PASSED", blockedAssessment.experimentResults().get(0).outcome());

        // Permissive policy (blockOnFailedExperiment=false, extreme warn/block thresholds) STILL never produces PASS on a failed experiment
        api.post().uri("/api/v1/deployments/policies")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeploymentPolicyRequest("Permissive Safety Check", paymentSvc.id(), 94, 99, true, false, false, false, true, 3, true))
                .retrieve().body(DeploymentPolicyView.class);
        DeploymentAssessmentView nonPassing = api.post().uri("/api/v1/deployments/evaluate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new EvaluateDeploymentRequest(
                        paymentSvc.id(),
                        "acme/payments",
                        44,
                        "sha-still-bad",
                        "v2.2.1-rc1",
                        "PULL_REQUEST",
                        "STAGING",
                        List.of("services/payment/retry-policy.yml"),
                        mockBaseUrl()
                ))
                .retrieve()
                .body(DeploymentAssessmentView.class);
        assertNotEquals(DeploymentDecision.PASS, nonPassing.decision());
        assertEquals(DeploymentDecision.BLOCK, nonPassing.decision());

        // ENGINEER role cannot modify release policies (ADMIN/OWNER only -> 403 Forbidden)
        api.post().uri("/api/v1/organizations/current/members")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Eli Eng", "eli-dep@liveops.io", "Password123!", Role.ENGINEER))
                .retrieve()
                .body(UserView.class);
        AuthResponse engAuth = client(null).post().uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest("eli-dep@liveops.io", "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(HttpClientErrorException.class, () ->
                client(engAuth.token()).post().uri("/api/v1/deployments/policies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new DeploymentPolicyRequest("Override", null, 50, 80, false, false, false, false, false, 1, true))
                        .retrieve().body(DeploymentPolicyView.class)).getStatusCode());
    }
}
