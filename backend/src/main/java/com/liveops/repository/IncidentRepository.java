package com.liveops.repository;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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
    Optional<Incident> findFirstByTenantIdAndServiceIdAndGroupKeyAndStatusInAndUpdatedAtAfterOrderByUpdatedAtDesc(
            UUID tenantId,
            UUID serviceId,
            String groupKey,
            Collection<IncidentStatus> statuses,
            Instant updatedAfter
    );
    @Query("""
            SELECT i FROM Incident i
            WHERE i.tenantId = :tenantId
              AND (:status IS NULL OR i.status = :status)
              AND (:severity IS NULL OR i.severity = :severity)
              AND (:serviceId IS NULL OR i.serviceId = :serviceId)
            ORDER BY i.updatedAt DESC
            """)
    List<Incident> searchIncidents(
            @Param("tenantId") UUID tenantId,
            @Param("status") IncidentStatus status,
            @Param("severity") IncidentSeverity severity,
            @Param("serviceId") UUID serviceId
    );
    List<Incident> findByStatusAndEscalatedFalseAndAckDueAtBefore(IncidentStatus status, Instant cutoff);
    List<Incident> findByStatusInAndSlaBreachedFalseAndResolveDueAtBefore(
            Collection<IncidentStatus> statuses,
            Instant cutoff
    );
}
