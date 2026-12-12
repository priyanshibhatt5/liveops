package com.liveops.modules.alerts;

import com.liveops.domain.IncidentSeverity;
import com.liveops.modules.alerts.AlertRecord.AlertRecordStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AlertRecordRepository extends JpaRepository<AlertRecord, UUID> {

    Optional<AlertRecord> findByTenantIdAndIdempotencyKey(UUID tenantId, String idempotencyKey);

    Optional<AlertRecord> findByIdAndTenantId(UUID id, UUID tenantId);

    List<AlertRecord> findByTenantIdAndServiceIdOrderByReceivedAtDesc(UUID tenantId, UUID serviceId, Pageable pageable);

    List<AlertRecord> findByTenantIdAndIncidentIdOrderByReceivedAtDesc(UUID tenantId, UUID incidentId, Pageable pageable);

    List<AlertRecord> findByTenantIdOrderByReceivedAtDesc(UUID tenantId, Pageable pageable);

    List<AlertRecord> findByTenantIdAndReceivedAtBetweenOrderByReceivedAtDesc(
            UUID tenantId, Instant from, Instant to);

    @Query("""
            SELECT a FROM AlertRecord a
            WHERE a.tenantId = :tenantId
              AND (:serviceId IS NULL OR a.serviceId = :serviceId)
              AND (:status IS NULL OR a.status = :status)
              AND (:severity IS NULL OR a.severity = :severity)
            ORDER BY a.receivedAt DESC
            """)
    List<AlertRecord> searchAlerts(
            @Param("tenantId") UUID tenantId,
            @Param("serviceId") UUID serviceId,
            @Param("status") AlertRecordStatus status,
            @Param("severity") IncidentSeverity severity,
            Pageable pageable
    );

    long countByTenantIdAndFingerprint(UUID tenantId, String fingerprint);

    @Modifying
    @Query("DELETE FROM AlertRecord a WHERE a.receivedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
