package com.liveops.repository;

import com.liveops.domain.DeadLetterEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeadLetterEventRepository extends JpaRepository<DeadLetterEvent, UUID> {
    List<DeadLetterEvent> findTop50ByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    Optional<DeadLetterEvent> findByIdAndTenantId(UUID id, UUID tenantId);
}
