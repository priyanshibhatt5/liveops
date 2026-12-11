package com.liveops.web;

import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import com.liveops.modules.alerts.AlertDtos.AlertRecordView;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.IncidentService;
import com.liveops.web.dto.IncidentDtos.*;
import com.liveops.web.dto.OperationsDtos.NotificationLogView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/incidents", "/api/v1/incidents"})
public class IncidentController {

    private final IncidentService incidentService;

    public IncidentController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @GetMapping
    public List<IncidentView> list(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) IncidentStatus status,
            @RequestParam(required = false) IncidentSeverity severity,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) String search
    ) {
        return incidentService.listIncidents(principal.tenantId(), status, severity, serviceId, search);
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

    @PostMapping("/{incidentId}/investigate")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView investigate(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestBody(required = false) InvestigateIncidentRequest request
    ) {
        return incidentService.startInvestigation(principal, incidentId, request != null ? request.note() : null);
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
            @PathVariable UUID incidentId,
            @RequestBody(required = false) ResolveIncidentRequest request
    ) {
        return incidentService.resolve(principal, incidentId, request != null ? request.resolutionNote() : null);
    }

    @PostMapping("/{incidentId}/reopen")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentView reopen(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestBody(required = false) ReopenIncidentRequest request
    ) {
        return incidentService.reopen(principal, incidentId, request != null ? request.reason() : null);
    }

    @GetMapping("/{incidentId}/events")
    public List<IncidentEventView> events(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestParam(required = false) Instant after
    ) {
        return incidentService.listEvents(principal.tenantId(), incidentId, after);
    }

    @PostMapping("/{incidentId}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentEventView addNote(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody InvestigationNoteRequest request
    ) {
        return incidentService.addInvestigationNote(principal, incidentId, request.note(), request.clientMessageId());
    }

    @PostMapping("/{incidentId}/chat")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public IncidentEventView chat(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody ChatMessageRequest request
    ) {
        return incidentService.postChatMessage(principal, incidentId, request.message(), request.clientMessageId());
    }

    @GetMapping("/{incidentId}/alerts")
    public List<AlertRecordView> correlatedAlerts(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.listIncidentAlerts(principal.tenantId(), incidentId);
    }

    @GetMapping("/{incidentId}/notifications")
    public List<NotificationLogView> notifications(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId
    ) {
        return incidentService.listIncidentNotifications(principal.tenantId(), incidentId);
    }
}
