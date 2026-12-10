package com.liveops.repository;

import com.liveops.domain.Runbook;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RunbookRepository extends JpaRepository<Runbook, UUID> {
    List<Runbook> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<Runbook> findByTenantIdAndServiceIdOrderByCreatedAtDesc(UUID tenantId, UUID serviceId);
    Optional<Runbook> findByIdAndTenantId(UUID id, UUID tenantId);
}
