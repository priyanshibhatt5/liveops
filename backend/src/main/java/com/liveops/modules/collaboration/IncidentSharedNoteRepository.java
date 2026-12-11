package com.liveops.modules.collaboration;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface IncidentSharedNoteRepository extends JpaRepository<IncidentSharedNote, UUID> {
    Optional<IncidentSharedNote> findByTenantIdAndIncidentId(UUID tenantId, UUID incidentId);
}
