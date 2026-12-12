package com.liveops.modules.intelligence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentIntelligenceSnapshotRepository extends JpaRepository<IncidentIntelligenceSnapshot, UUID> {
    Optional<IncidentIntelligenceSnapshot> findByTenantIdAndIncidentId(UUID tenantId, UUID incidentId);
    List<IncidentIntelligenceSnapshot> findByTenantIdOrderByComputedAtDesc(UUID tenantId);
    List<IncidentIntelligenceSnapshot> findTop20ByTenantIdOrderByComputedAtDesc(UUID tenantId);
}
