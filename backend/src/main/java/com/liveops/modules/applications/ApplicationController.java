package com.liveops.modules.applications;

import com.liveops.modules.applications.ApplicationService.ApplicationView;
import com.liveops.modules.applications.ApplicationService.CreateApplicationRequest;
import com.liveops.modules.applications.IngestionApiKeyService.ApiKeyView;
import com.liveops.modules.applications.IngestionApiKeyService.CreateApiKeyRequest;
import com.liveops.modules.applications.IngestionApiKeyService.CreatedApiKeyView;
import com.liveops.security.LiveOpsPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ApplicationController {

    private final ApplicationService applicationService;
    private final IngestionApiKeyService apiKeyService;

    public ApplicationController(
            ApplicationService applicationService,
            IngestionApiKeyService apiKeyService
    ) {
        this.applicationService = applicationService;
        this.apiKeyService = apiKeyService;
    }

    @GetMapping("/applications")
    public List<ApplicationView> list(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return applicationService.list(principal.tenantId());
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public ApplicationView create(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateApplicationRequest request
    ) {
        return applicationService.create(principal, request);
    }

    @GetMapping("/applications/{appId}")
    public ApplicationView get(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID appId
    ) {
        return applicationService.get(principal.tenantId(), appId);
    }

    @GetMapping("/applications/{appId}/api-keys")
    public List<ApiKeyView> listKeys(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID appId
    ) {
        return apiKeyService.listKeys(principal.tenantId(), appId);
    }

    @PostMapping("/applications/{appId}/api-keys")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public CreatedApiKeyView createKey(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID appId,
            @Valid @RequestBody CreateApiKeyRequest request
    ) {
        return apiKeyService.createKey(principal, appId, request);
    }

    @PostMapping("/applications/{appId}/api-keys/{keyId}/rotate")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public CreatedApiKeyView rotateKey(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID keyId
    ) {
        return apiKeyService.rotateKey(principal, appId, keyId);
    }

    @DeleteMapping("/applications/{appId}/api-keys/{keyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public void revokeKey(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID appId,
            @PathVariable UUID keyId
    ) {
        apiKeyService.revokeKey(principal, appId, keyId);
    }

    @GetMapping("/ingestion/whoami")
    @PreAuthorize("hasRole('INGESTION')")
    public ApiKeyPrincipal whoami(@AuthenticationPrincipal ApiKeyPrincipal principal) {
        return principal;
    }
}
