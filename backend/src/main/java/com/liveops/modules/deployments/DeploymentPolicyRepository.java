package com.liveops.modules.deployments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeploymentPolicyRepository extends JpaRepository<DeploymentPolicy, UUID> {
    List<DeploymentPolicy> findByTenantIdOrderByUpdatedAtDesc(UUID tenantId);
    Optional<DeploymentPolicy> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<DeploymentPolicy> findFirstByTenantIdAndServiceIdAndEnabledTrueOrderByUpdatedAtDesc(
            UUID tenantId, UUID serviceId);
    Optional<DeploymentPolicy> findFirstByTenantIdAndServiceIdIsNullAndEnabledTrueOrderByUpdatedAtDesc(UUID tenantId);
}
