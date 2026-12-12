package com.liveops.modules.deployments;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeploymentAssessmentRepository extends JpaRepository<DeploymentAssessment, UUID> {
    Optional<DeploymentAssessment> findByIdAndTenantId(UUID id, UUID tenantId);
    List<DeploymentAssessment> findByTenantIdOrderByCreatedAtDesc(UUID tenantId, Pageable pageable);
    List<DeploymentAssessment> findByTenantIdAndServiceIdOrderByCreatedAtDesc(
            UUID tenantId, UUID serviceId, Pageable pageable);
}
