package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.MonitoredServiceService;
import com.liveops.web.dto.ServiceDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/services")
public class ServiceController {

    private final MonitoredServiceService serviceManager;

    public ServiceController(MonitoredServiceService serviceManager) {
        this.serviceManager = serviceManager;
    }

    @GetMapping
    public List<ServiceView> list(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return serviceManager.listServices(principal.tenantId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ServiceView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateServiceRequest request
    ) {
        return serviceManager.createService(principal.tenantId(), request);
    }

    @GetMapping("/{serviceId}/checks")
    public List<HealthCheckLogView> checks(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID serviceId
    ) {
        return serviceManager.listLogs(principal.tenantId(), serviceId);
    }

    @PatchMapping("/{serviceId}/toggle")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ServiceView toggle(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID serviceId,
            @RequestBody ToggleServiceRequest request
    ) {
        return serviceManager.toggleEnabled(principal.tenantId(), serviceId, request.enabled());
    }

    @PostMapping("/{serviceId}/probe")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ServiceView probeNow(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID serviceId
    ) {
        return serviceManager.probeNow(principal.tenantId(), serviceId);
    }
}
