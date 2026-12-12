package com.liveops.web;

import com.liveops.domain.MonitoredService;
import com.liveops.domain.Role;
import com.liveops.modules.alerts.AlertDtos.AlertRecordView;
import com.liveops.modules.alerts.AlertIngestionService;
import com.liveops.modules.applications.ApiKeyPrincipal;
import com.liveops.modules.audit.AuditService;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.IncidentService;
import com.liveops.service.NotFoundException;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.IncidentDtos.WebhookAlertRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Objects;

@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final MonitoredServiceRepository serviceRepository;
    private final AlertIngestionService alertIngestionService;
    private final IncidentService incidentService;
    private final AuditService auditService;

    public WebhookController(
            MonitoredServiceRepository serviceRepository,
            AlertIngestionService alertIngestionService,
            IncidentService incidentService,
            AuditService auditService
    ) {
        this.serviceRepository = serviceRepository;
        this.alertIngestionService = alertIngestionService;
        this.incidentService = incidentService;
        this.auditService = auditService;
    }

    @PostMapping("/alerts/{serviceKey}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public IncidentView ingestAlert(
            @PathVariable String serviceKey,
            Authentication authentication,
            @Valid @RequestBody WebhookAlertRequest request
    ) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Authentication required to ingest service webhook alerts");
        }

        MonitoredService service = serviceRepository.findByServiceKey(serviceKey)
                .orElseThrow(() -> new NotFoundException("Unknown service webhook key"));

        Object principal = authentication.getPrincipal();
        if (principal instanceof ApiKeyPrincipal akp) {
            boolean tenantMismatch = !akp.tenantId().equals(service.getTenantId());
            boolean appMismatch = service.getApplicationId() != null
                    && !Objects.equals(akp.applicationId(), service.getApplicationId());
            if (tenantMismatch || appMismatch) {
                auditService.record(
                        akp.tenantId(),
                        akp.keyId(),
                        "api-key:" + akp.keyPrefix(),
                        "INGESTION_OWNERSHIP_DENIED",
                        "MONITORED_SERVICE",
                        service.getId().toString(),
                        "API key does not own legacy alert webhook serviceKey " + serviceKey
                );
                throw new AccessDeniedException("API key does not own target webhook service");
            }
        } else if (principal instanceof LiveOpsPrincipal lp) {
            if (!lp.tenantId().equals(service.getTenantId())) {
                auditService.record(
                        lp.tenantId(),
                        lp.userId(),
                        lp.email(),
                        "INGESTION_OWNERSHIP_DENIED",
                        "MONITORED_SERVICE",
                        service.getId().toString(),
                        "Cross-tenant alert webhook ingestion attempt for serviceKey " + serviceKey
                );
                throw new AccessDeniedException("Service does not belong to authenticated organization");
            }
            if (lp.role() == Role.VIEWER) {
                throw new AccessDeniedException("VIEWER role cannot trigger webhook alerts");
            }
        } else {
            throw new AccessDeniedException("Unsupported authentication principal for webhook ingestion");
        }

        AlertRecordView record = alertIngestionService.ingestServiceWebhookAlert(
                service,
                request.title().trim(),
                request.description(),
                request.severity(),
                request.fingerprint()
        );
        return incidentService.getIncident(service.getTenantId(), record.incidentId());
    }
}
