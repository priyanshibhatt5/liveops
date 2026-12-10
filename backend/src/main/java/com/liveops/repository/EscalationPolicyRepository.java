package com.liveops.repository;

import com.liveops.domain.EscalationPolicy;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EscalationPolicyRepository extends JpaRepository<EscalationPolicy, UUID> {
    List<EscalationPolicy> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<EscalationPolicy> findFirstByTenantIdAndEnabledTrueOrderByCreatedAtDesc(UUID tenantId);
    Optional<EscalationPolicy> findByIdAndTenantId(UUID id, UUID tenantId);
}
