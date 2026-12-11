package com.liveops.modules.experiments;

import com.liveops.modules.experiments.RegressionDtos.*;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/regression")
public class RegressionScenarioController {

    private final RegressionScenarioService scenarioService;

    public RegressionScenarioController(RegressionScenarioService scenarioService) {
        this.scenarioService = scenarioService;
    }

    @GetMapping("/summary")
    public RegressionSuiteSummaryView summary(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return scenarioService.getSuiteSummary(principal.tenantId());
    }

    @GetMapping("/scenarios")
    public List<FailureScenarioView> listScenarios(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(defaultValue = "false") boolean verifiedOnly,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) ExperimentFailureType failureType,
            @RequestParam(required = false) ScenarioStatus status
    ) {
        return scenarioService.listScenarios(principal.tenantId(), verifiedOnly, serviceId, failureType, status);
    }

    @GetMapping("/scenarios/{scenarioId}")
    public FailureScenarioView getScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId
    ) {
        return scenarioService.getScenario(principal.tenantId(), scenarioId);
    }

    @PostMapping("/incidents/{incidentId}/generate")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView generateFromIncident(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody(required = false) GenerateScenarioRequest request
    ) {
        return scenarioService.generateFromResolvedIncident(principal, incidentId, request);
    }

    @PostMapping("/scenarios")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView createScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateScenarioRequest request
    ) {
        return scenarioService.createScenario(principal, request);
    }

    @PutMapping("/scenarios/{scenarioId}")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView updateScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody UpdateScenarioRequest request
    ) {
        return scenarioService.updateScenario(principal, scenarioId, request);
    }

    @PostMapping("/scenarios/{scenarioId}/approve")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView approveScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody(required = false) ApproveScenarioRequest request
    ) {
        return scenarioService.approveScenario(principal, scenarioId, request);
    }

    @PostMapping("/scenarios/{scenarioId}/archive")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView archiveScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId
    ) {
        return scenarioService.archiveScenario(principal, scenarioId);
    }

    @PostMapping("/scenarios/{scenarioId}/clone")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public FailureScenarioView cloneScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody(required = false) CloneScenarioRequest request
    ) {
        return scenarioService.cloneScenario(principal, scenarioId, request);
    }

    @PostMapping("/scenarios/{scenarioId}/execute")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ExperimentExecutionView executeScenario(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID scenarioId,
            @Valid @RequestBody(required = false) ExecuteScenarioRequest request
    ) {
        return scenarioService.executeScenario(principal, scenarioId, request);
    }

    @GetMapping("/executions")
    public List<ExperimentExecutionView> listExecutions(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID scenarioId,
            @RequestParam(defaultValue = "25") int limit
    ) {
        return scenarioService.listExecutions(principal.tenantId(), scenarioId, limit);
    }

    @GetMapping("/executions/{executionId}")
    public ExperimentExecutionView getExecution(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return scenarioService.getExecution(principal.tenantId(), executionId);
    }

    @PostMapping("/executions/{executionId}/cancel")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ExperimentExecutionView cancelExecution(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID executionId
    ) {
        return scenarioService.cancelExecution(principal, executionId);
    }
}
