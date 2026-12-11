package com.liveops.modules.organizations;

import com.liveops.domain.Role;
import com.liveops.domain.Tenant;
import com.liveops.domain.User;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.organizations.OrganizationMapper.OrganizationMemberView;
import com.liveops.modules.organizations.OrganizationMapper.OrganizationView;
import com.liveops.repository.TenantRepository;
import com.liveops.repository.UserRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.BadRequestException;
import com.liveops.service.NotFoundException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class OrganizationService {

    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 120) String name
    ) {}

    public record UpdateMemberRoleRequest(
            @NotNull Role role
    ) {}

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final OrganizationMapper mapper;
    private final AuditService auditService;

    public OrganizationService(
            TenantRepository tenantRepository,
            UserRepository userRepository,
            OrganizationMapper mapper,
            AuditService auditService
    ) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.mapper = mapper;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public OrganizationView getCurrent(UUID tenantId) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new NotFoundException("Organization not found"));
        return mapper.toOrganizationView(tenant, userRepository.countByTenantId(tenantId));
    }

    @Transactional
    public OrganizationView updateCurrent(LiveOpsPrincipal actor, UpdateOrganizationRequest request) {
        Tenant tenant = tenantRepository.findById(actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Organization not found"));
        String cleanName = request.name().trim();
        tenant.setName(cleanName);
        tenantRepository.save(tenant);

        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "ORG_UPDATED",
                "TENANT",
                tenant.getId().toString(),
                "Renamed organization to '" + cleanName + "'"
        );
        return mapper.toOrganizationView(tenant, userRepository.countByTenantId(actor.tenantId()));
    }

    @Transactional(readOnly = true)
    public List<OrganizationMemberView> listMembers(UUID tenantId) {
        return userRepository.findByTenantIdOrderByFullNameAsc(tenantId)
                .stream()
                .map(mapper::toMemberView)
                .toList();
    }

    @Transactional
    public OrganizationMemberView updateMemberRole(
            LiveOpsPrincipal actor,
            UUID targetUserId,
            Role newRole
    ) {
        User target = userRepository.findByIdAndTenantId(targetUserId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Member not found in organization"));

        // Only ORGANIZATION_OWNER can grant or modify ORGANIZATION_OWNER / ADMIN privileges
        boolean touchesPrivilegedRole = target.getRole() == Role.ORGANIZATION_OWNER
                || target.getRole() == Role.ADMIN
                || newRole == Role.ORGANIZATION_OWNER
                || newRole == Role.ADMIN;
        if (touchesPrivilegedRole && actor.role() != Role.ORGANIZATION_OWNER) {
            throw new AccessDeniedException("Only organization owner can manage owner or admin roles");
        }

        if (target.getRole() == Role.ORGANIZATION_OWNER
                && newRole != Role.ORGANIZATION_OWNER
                && userRepository.countByTenantIdAndRole(actor.tenantId(), Role.ORGANIZATION_OWNER) <= 1) {
            throw new BadRequestException("Organization must retain at least one organization owner");
        }

        Role previousRole = target.getRole();
        target.setRole(newRole);
        userRepository.save(target);

        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "ORG_MEMBER_ROLE_UPDATED",
                "USER",
                target.getId().toString(),
                "Changed role for " + target.getEmail() + " from " + previousRole + " to " + newRole
        );
        return mapper.toMemberView(target);
    }

    @Transactional
    public void removeMember(LiveOpsPrincipal actor, UUID targetUserId) {
        if (actor.userId().equals(targetUserId)) {
            throw new BadRequestException("Cannot remove your own account");
        }
        User target = userRepository.findByIdAndTenantId(targetUserId, actor.tenantId())
                .orElseThrow(() -> new NotFoundException("Member not found in organization"));

        if ((target.getRole() == Role.ORGANIZATION_OWNER || target.getRole() == Role.ADMIN)
                && actor.role() != Role.ORGANIZATION_OWNER) {
            throw new AccessDeniedException("Only organization owner can remove an owner or admin");
        }
        if (target.getRole() == Role.ORGANIZATION_OWNER
                && userRepository.countByTenantIdAndRole(actor.tenantId(), Role.ORGANIZATION_OWNER) <= 1) {
            throw new BadRequestException("Cannot remove the last organization owner");
        }

        userRepository.delete(target);
        auditService.record(
                actor.tenantId(),
                actor.userId(),
                actor.email(),
                "ORG_MEMBER_REMOVED",
                "USER",
                target.getId().toString(),
                "Removed member " + target.getEmail()
        );
    }
}
