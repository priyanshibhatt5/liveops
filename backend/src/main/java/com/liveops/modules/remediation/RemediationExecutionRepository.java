package com.liveops.modules.remediation;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RemediationExecutionRepository extends JpaRepository<RemediationExecution, UUID> {
    Optional<RemediationExecution> findByIdAndTenantId(UUID id, UUID tenantId);
    List<RemediationExecution> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    List<RemediationExecution> findByTenantIdAndIncidentIdOrderByCreatedAtDesc(
            UUID tenantId, UUID incidentId, Pageable pageable);
    List<RemediationExecution> findByTenantIdAndServiceIdOrderByCreatedAtDesc(
            UUID tenantId, UUID serviceId, Pageable pageable);
}
