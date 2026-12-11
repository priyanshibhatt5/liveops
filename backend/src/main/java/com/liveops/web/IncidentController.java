package com.liveops.web;

import com.liveops.domain.IncidentStatus;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.IncidentService;
import com.liveops.web.dto.IncidentDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @GetMapping
    public List<IncidentView> list(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) IncidentStatus status
    ) {
        return incidentService.listIncidents(principal.tenantId(), status);
    }

    @GetMapping("/{incidentId}")
    public IncidentView get(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.getIncident(principal.tenantId(), incidentId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateIncidentRequest request
    ) {
        return incidentService.createManualIncident(principal, request);
    }

    @PostMapping("/{incidentId}/acknowledge")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView acknowledge(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.acknowledge(principal, incidentId);
    }

    @PostMapping("/{incidentId}/assign")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView assign(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody AssignIncidentRequest request
    ) {
        return incidentService.assign(principal, incidentId, request.assigneeId());
    }

    @PostMapping("/{incidentId}/resolve")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView resolve(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.resolve(principal, incidentId);
    }

    @GetMapping("/{incidentId}/events")
    public List<IncidentEventView> events(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.listEvents(principal.tenantId(), incidentId);
    }

    @PostMapping("/{incidentId}/chat")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentEventView chat(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody ChatMessageRequest request
    ) {
        return incidentService.postChatMessage(principal, incidentId, request.message());
    }
}
