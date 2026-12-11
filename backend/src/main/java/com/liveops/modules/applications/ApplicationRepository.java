package com.liveops.modules.applications;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {
    List<Application> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<Application> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndSlug(UUID tenantId, String slug);
}
