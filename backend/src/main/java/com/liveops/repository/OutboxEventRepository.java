package com.liveops.repository;

import com.liveops.domain.OutboxEvent;
import com.liveops.domain.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {
    List<OutboxEvent> findTop50ByStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
            OutboxStatus status,
            Instant now
    );
    List<OutboxEvent> findTop50ByTenantIdAndStatusAndNextRetryAtLessThanEqualOrderByCreatedAtAsc(
            UUID tenantId,
            OutboxStatus status,
            Instant now
    );
    List<OutboxEvent> findTop50ByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    long countByTenantIdAndStatus(UUID tenantId, OutboxStatus status);
}
