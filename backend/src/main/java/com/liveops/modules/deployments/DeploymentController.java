package com.liveops.modules.deployments;

import com.liveops.modules.deployments.DeploymentDtos.*;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class DeploymentController {

    private final GitHubConnectionService connectionService;
    private final DeploymentPolicyService policyService;
    private final DeploymentIntelligenceService intelligenceService;

    public DeploymentController(
            GitHubConnectionService connectionService,
            DeploymentPolicyService policyService,
            DeploymentIntelligenceService intelligenceService
    ) {
        this.connectionService = connectionService;
        this.policyService = policyService;
        this.intelligenceService = intelligenceService;
    }

    @GetMapping("/api/v1/github/oauth/config")
    public GitHubOAuthAuthorizeView getOAuthConfig() {
        return connectionService.getOAuthConfig();
    }

    @PostMapping("/api/v1/github/oauth/exchange")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public GitHubConnectionView exchangeOAuthCode(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody GitHubOAuthExchangeRequest request
    ) {
        return connectionService.exchangeOAuthCode(principal, request);
    }

    @GetMapping("/api/v1/github/connections")
    public List<GitHubConnectionView> listConnections(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return connectionService.listConnections(principal.tenantId());
    }

    @PostMapping("/api/v1/github/connections")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public GitHubConnectionView upsertConnection(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody GitHubConnectionRequest request
    ) {
        return connectionService.upsertConnection(principal, request);
    }

    @PostMapping("/api/v1/github/connections/{connectionId}/verify")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public GitHubConnectionView verifyConnection(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID connectionId
    ) {
        return connectionService.verifyConnection(principal, connectionId);
    }

    @GetMapping("/api/v1/github/deliveries")
    public List<GitHubWebhookDeliveryView> listDeliveries(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(defaultValue = "25") int limit
    ) {
        return connectionService.listDeliveries(principal.tenantId(), limit);
    }

    @PostMapping("/api/v1/webhooks/github/{serviceKey}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public GitHubWebhookIngestResult receiveWebhookV1(
            @PathVariable String serviceKey,
            @RequestHeader(value = "X-GitHub-Event", defaultValue = "push") String eventType,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody String rawPayload
    ) {
        return intelligenceService.ingestWebhookAndAssess(serviceKey, eventType, deliveryId, signature, rawPayload);
    }

    @GetMapping("/api/v1/deployments/summary")
    public DeploymentSummaryView summary(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return intelligenceService.getSummary(principal.tenantId());
    }

    @GetMapping("/api/v1/deployments/policies")
    public List<DeploymentPolicyView> listPolicies(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return policyService.listPolicies(principal.tenantId());
    }

    @PostMapping("/api/v1/deployments/policies")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public DeploymentPolicyView upsertPolicy(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody DeploymentPolicyRequest request
    ) {
        return policyService.upsertPolicy(principal, request);
    }

    @PostMapping("/api/v1/deployments/evaluate")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public DeploymentAssessmentView evaluateDeployment(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody EvaluateDeploymentRequest request
    ) {
        return intelligenceService.evaluateDeployment(principal, request);
    }

    @GetMapping("/api/v1/deployments")
    public List<DeploymentAssessmentView> listAssessments(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(defaultValue = "25") int limit
    ) {
        return intelligenceService.listAssessments(principal.tenantId(), serviceId, limit);
    }

    @GetMapping("/api/v1/deployments/{assessmentId}")
    public DeploymentAssessmentView getAssessment(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID assessmentId
    ) {
        return intelligenceService.getAssessment(principal.tenantId(), assessmentId);
    }
}
