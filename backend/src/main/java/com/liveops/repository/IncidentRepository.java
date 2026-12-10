package com.liveops.repository;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentRepository extends JpaRepository<Incident, UUID> {
    List<Incident> findByTenantIdOrderByUpdatedAtDesc(UUID tenantId);
    List<Incident> findByTenantIdAndStatusOrderByUpdatedAtDesc(UUID tenantId, IncidentStatus status);
    Optional<Incident> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<Incident> findFirstByTenantIdAndFingerprintAndStatusIn(
            UUID tenantId,
            String fingerprint,
            Collection<IncidentStatus> statuses
    );
    List<Incident> findByStatusAndEscalatedFalseAndAckDueAtBefore(IncidentStatus status, Instant cutoff);
    List<Incident> findByStatusInAndSlaBreachedFalseAndResolveDueAtBefore(
            Collection<IncidentStatus> statuses,
            Instant cutoff
    );
}
