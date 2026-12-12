package com.liveops.modules.remediation;

import com.liveops.modules.remediation.RemediationDtos.*;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/remediation")
public class RemediationController {

    private final SafeRemediationService remediationService;

    public RemediationController(SafeRemediationService remediationService) {
        this.remediationService = remediationService;
    }

    @GetMapping("/actions")
    public List<AllowlistedActionCatalogItem> listAllowlistedActions() {
        return remediationService.getActionCatalog();
    }

    @GetMapping("/stats")
    public RemediationStatsSummaryView stats(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return remediationService.getStats(principal.tenantId());
    }

    @PutMapping("/runbooks/{runbookId}/config")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public Map<String, Object> configureRunbook(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID runbookId,
            @Valid @RequestBody ConfigureRunbookRemediationRequest request
    ) {
        return remediationService.configureRunbook(principal, runbookId, request);
    }

    @PostMapping("/executions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public RemediationExecutionView requestRemediation(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody RequestRemediationRequest request
    ) {
        return remediationService.requestRemediation(principal, request);
    }

    @PostMapping("/executions/{executionId}/approve")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public RemediationExecutionView approve(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId,
            @Valid @RequestBody(required = false) RemediationApprovalRequest request
    ) {
        return remediationService.approve(principal, executionId, request);
    }

    @PostMapping("/executions/{executionId}/reject")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public RemediationExecutionView reject(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId,
            @Valid @RequestBody(required = false) RemediationApprovalRequest request
    ) {
        return remediationService.reject(principal, executionId, request);
    }

    @PostMapping("/executions/{executionId}/execute")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public RemediationExecutionView execute(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return remediationService.startExecution(principal, executionId);
    }

    @PostMapping("/executions/{executionId}/cancel")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public RemediationExecutionView cancel(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return remediationService.cancelExecution(principal, executionId);
    }

    @PostMapping("/executions/{executionId}/rollback")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public RemediationExecutionView rollback(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return remediationService.rollback(principal, executionId);
    }

    @GetMapping("/executions")
    public List<RemediationExecutionView> listExecutions(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID incidentId,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(defaultValue = "25") int limit
    ) {
        return remediationService.listExecutions(principal.tenantId(), incidentId, serviceId, limit);
    }

    @GetMapping("/executions/{executionId}")
    public RemediationExecutionView getExecution(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return remediationService.getExecution(principal.tenantId(), executionId);
    }
}
