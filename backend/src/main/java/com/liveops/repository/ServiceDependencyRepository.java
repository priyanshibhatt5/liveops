package com.liveops.repository;

import com.liveops.domain.ServiceDependency;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ServiceDependencyRepository extends JpaRepository<ServiceDependency, UUID> {
    List<ServiceDependency> findByTenantId(UUID tenantId);
    Optional<ServiceDependency> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsBySourceServiceIdAndDependsOnServiceId(UUID sourceServiceId, UUID dependsOnServiceId);
}
