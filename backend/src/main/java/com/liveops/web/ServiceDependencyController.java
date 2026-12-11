package com.liveops.web;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.ServiceDependencyService;
import com.liveops.web.dto.OperationsDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/services", "/api/v1/services"})
public class ServiceDependencyController {

    private final ServiceDependencyService dependencyService;

    public ServiceDependencyController(ServiceDependencyService dependencyService) {
        this.dependencyService = dependencyService;
    }

    @GetMapping("/dependencies")
    public List<ServiceDependencyView> list(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return dependencyService.listDependencies(principal.tenantId());
    }

    @PostMapping("/dependencies")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ServiceDependencyView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateDependencyRequest request
    ) {
        return dependencyService.addDependency(principal.tenantId(), request);
    }

    @DeleteMapping("/dependencies/{dependencyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public void delete(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID dependencyId
    ) {
        dependencyService.removeDependency(principal.tenantId(), dependencyId);
    }

    @GetMapping("/{serviceId}/blast-radius")
    public BlastRadiusView blastRadius(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID serviceId
    ) {
        return dependencyService.computeBlastRadius(principal.tenantId(), serviceId);
    }
}
