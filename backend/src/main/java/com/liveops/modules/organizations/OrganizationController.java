package com.liveops.modules.organizations;

import com.liveops.modules.organizations.OrganizationMapper.OrganizationMemberView;
import com.liveops.modules.organizations.OrganizationMapper.OrganizationView;
import com.liveops.modules.organizations.OrganizationService.UpdateMemberRoleRequest;
import com.liveops.modules.organizations.OrganizationService.UpdateOrganizationRequest;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.AuthService;
import com.liveops.web.dto.AuthDtos.CreateMemberRequest;
import com.liveops.web.dto.AuthDtos.UserView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/current")
public class OrganizationController {

    private final OrganizationService organizationService;
    private final AuthService authService;

    public OrganizationController(OrganizationService organizationService, AuthService authService) {
        this.organizationService = organizationService;
        this.authService = authService;
    }

    @GetMapping
    public OrganizationView getCurrent(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return organizationService.getCurrent(principal.tenantId());
    }

    @PatchMapping
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public OrganizationView updateCurrent(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody UpdateOrganizationRequest request
    ) {
        return organizationService.updateCurrent(principal, request);
    }

    @GetMapping("/members")
    public List<OrganizationMemberView> listMembers(@AuthenticationPrincipal LiveOpsPrincipal principal) {
        return organizationService.listMembers(principal.tenantId());
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public UserView inviteMember(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @Valid @RequestBody CreateMemberRequest request
    ) {
        return authService.createMember(principal, request);
    }

    @PatchMapping("/members/{userId}/role")
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public OrganizationMemberView updateMemberRole(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateMemberRoleRequest request
    ) {
        return organizationService.updateMemberRole(principal, userId, request.role());
    }

    @DeleteMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN')")
    public void removeMember(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID userId
    ) {
        organizationService.removeMember(principal, userId);
    }
}
