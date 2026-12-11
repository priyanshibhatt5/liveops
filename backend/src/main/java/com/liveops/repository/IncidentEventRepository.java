package com.liveops.repository;

import com.liveops.domain.IncidentEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentEventRepository extends JpaRepository<IncidentEvent, UUID> {
    List<IncidentEvent> findByIncidentIdAndTenantIdOrderByCreatedAtAsc(UUID incidentId, UUID tenantId);
    List<IncidentEvent> findByIncidentIdAndTenantIdAndCreatedAtAfterOrderByCreatedAtAsc(
            UUID incidentId, UUID tenantId, Instant after);
    Optional<IncidentEvent> findByTenantIdAndIncidentIdAndClientMessageId(
            UUID tenantId, UUID incidentId, String clientMessageId);
}
