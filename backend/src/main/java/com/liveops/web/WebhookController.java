package com.liveops.web;

import com.liveops.domain.IncidentSource;
import com.liveops.domain.MonitoredService;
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
    private final IncidentService incidentService;

    public WebhookController(
            MonitoredServiceRepository serviceRepository,
            IncidentService incidentService
    ) {
        this.serviceRepository = serviceRepository;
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

        return incidentService.ingestAlert(
                service.getTenantId(),
                service.getId(),
                request.title().trim(),
                request.description(),
                request.severity(),
                IncidentSource.WEBHOOK,
                request.fingerprint()
        );
    }
}
