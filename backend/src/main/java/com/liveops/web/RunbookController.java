package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.RunbookService;
import com.liveops.web.dto.OperationsDtos.CreateRunbookRequest;
import com.liveops.web.dto.OperationsDtos.ExecuteRunbookRequest;
import com.liveops.web.dto.OperationsDtos.NotificationLogView;
import com.liveops.web.dto.OperationsDtos.RunbookView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/runbooks")
public class RunbookController {

    private final RunbookService runbookService;

    public RunbookController(RunbookService runbookService) {
        this.runbookService = runbookService;
    }

    @GetMapping
    public List<RunbookView> list(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID serviceId
    ) {
        return runbookService.list(principal.tenantId(), serviceId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public RunbookView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateRunbookRequest request
    ) {
        return runbookService.create(principal.tenantId(), request);
    }

    @DeleteMapping("/{runbookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public void delete(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID runbookId
    ) {
        runbookService.delete(principal.tenantId(), runbookId);
    }

    @PostMapping("/{runbookId}/execute")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public NotificationLogView execute(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID runbookId,
            @RequestBody(required = false) ExecuteRunbookRequest request
    ) {
        UUID incidentId = request != null ? request.incidentId() : null;
        return runbookService.execute(principal, runbookId, incidentId);
    }
}
