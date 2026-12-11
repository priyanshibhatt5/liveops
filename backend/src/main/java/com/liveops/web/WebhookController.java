package com.liveops.web;

import com.liveops.domain.MonitoredService;
import com.liveops.modules.alerts.AlertDtos.AlertRecordView;
import com.liveops.modules.alerts.AlertIngestionService;
import com.liveops.repository.MonitoredServiceRepository;
import com.liveops.service.IncidentService;
import com.liveops.service.NotFoundException;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import com.liveops.web.dto.IncidentDtos.WebhookAlertRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final MonitoredServiceRepository serviceRepository;
    private final AlertIngestionService alertIngestionService;
    private final IncidentService incidentService;

    public WebhookController(
            MonitoredServiceRepository serviceRepository,
            AlertIngestionService alertIngestionService,
            IncidentService incidentService
    ) {
        this.serviceRepository = serviceRepository;
        this.alertIngestionService = alertIngestionService;
        this.incidentService = incidentService;
    }

    @PostMapping("/alerts/{serviceKey}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public IncidentView ingestAlert(
            @PathVariable String serviceKey,
            @Valid @RequestBody WebhookAlertRequest request
    ) {
        MonitoredService service = serviceRepository.findByServiceKey(serviceKey)
                .orElseThrow(() -> new NotFoundException("Unknown service webhook key"));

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
