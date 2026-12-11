package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.alerts.AlertDtos.*;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
public class AlertIngestionController {

    private final AlertIngestionService alertService;

    public AlertIngestionController(AlertIngestionService alertService) {
        this.alertService = alertService;
    }

    @PostMapping("/api/v1/telemetry/alerts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('INGESTION')")
    public AlertRecordView ingestApiAlert(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody IngestAlertRequest request
    ) {
        return alertService.ingestApiAlert(principal, idempotencyKey, request);
    }

    @PostMapping("/api/v1/webhooks/alertmanager/{serviceKey}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AlertmanagerIngestResponse ingestAlertmanagerByServiceKey(
            @PathVariable String serviceKey,
            Authentication authentication,
            @Valid @RequestBody AlertmanagerWebhookRequest payload
    ) {
        ApiKeyPrincipal keyPrincipal = (authentication != null && authentication.getPrincipal() instanceof ApiKeyPrincipal akp)
                ? akp
                : null;
        return alertService.ingestAlertmanagerWebhook(serviceKey, keyPrincipal, payload);
    }

    @PostMapping("/api/v1/webhooks/alertmanager")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('INGESTION')")
    public AlertmanagerIngestResponse ingestAlertmanagerByApiKey(
            @AuthenticationPrincipal ApiKeyPrincipal principal,
            @Valid @RequestBody AlertmanagerWebhookRequest payload
    ) {
        return alertService.ingestAlertmanagerViaApiKey(principal, payload);
    }

    @GetMapping({"/api/v1/telemetry/alerts", "/api/v1/alerts"})
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER', 'VIEWER')")
    public List<AlertRecordView> listAlerts(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) AlertRecordStatus status,
            @RequestParam(required = false) IncidentSeverity severity,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return alertService.listAlerts(principal.tenantId(), serviceId, status, severity, limit);
    }

    @GetMapping("/api/v1/alerts/{alertId}")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER', 'VIEWER')")
    public AlertRecordView getAlert(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID alertId
    ) {
        return alertService.getAlert(principal.tenantId(), alertId);
    }
}
