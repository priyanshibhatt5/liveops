package com.liveops.modules.organizations;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TeamMemberRepository extends JpaRepository<TeamMember, UUID> {
    List<TeamMember> findByTeamIdAndTenantIdOrderByCreatedAtAsc(UUID teamId, UUID tenantId);
    Optional<TeamMember> findByTeamIdAndUserIdAndTenantId(UUID teamId, UUID userId, UUID tenantId);
    boolean existsByTeamIdAndUserId(UUID teamId, UUID userId);
    long countByTeamIdAndTenantId(UUID teamId, UUID tenantId);
}
