package com.liveops.modules.intelligence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentSimilarityFeedbackRepository extends JpaRepository<IncidentSimilarityFeedback, UUID> {
    List<IncidentSimilarityFeedback> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<IncidentSimilarityFeedback> findByTenantIdAndIncidentIdOrderByCreatedAtDesc(UUID tenantId, UUID incidentId);
    Optional<IncidentSimilarityFeedback> findByTenantIdAndIncidentIdAndSimilarIncidentId(
            UUID tenantId, UUID incidentId, UUID similarIncidentId);
}
