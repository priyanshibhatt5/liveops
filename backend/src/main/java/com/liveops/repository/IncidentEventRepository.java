package com.liveops.repository;

import com.liveops.domain.IncidentEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface IncidentEventRepository extends JpaRepository<IncidentEvent, UUID> {
    List<IncidentEvent> findByIncidentIdAndTenantIdOrderByCreatedAtAsc(UUID incidentId, UUID tenantId);
}
