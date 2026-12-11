package com.liveops.modules.applications;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IngestionApiKeyRepository extends JpaRepository<IngestionApiKey, UUID> {
    List<IngestionApiKey> findByApplicationIdAndTenantIdOrderByCreatedAtDesc(UUID applicationId, UUID tenantId);
    Optional<IngestionApiKey> findByIdAndApplicationIdAndTenantId(UUID id, UUID applicationId, UUID tenantId);
    Optional<IngestionApiKey> findByKeyHashAndActiveTrue(String keyHash);
    Optional<IngestionApiKey> findByKeyHash(String keyHash);
}
