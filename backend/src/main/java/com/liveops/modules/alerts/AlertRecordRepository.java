package com.liveops.modules.alerts;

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

    List<AlertRecord> findByTenantIdAndServiceIdOrderByReceivedAtDesc(UUID tenantId, UUID serviceId, Pageable pageable);

    List<AlertRecord> findByTenantIdOrderByReceivedAtDesc(UUID tenantId, Pageable pageable);

    long countByTenantIdAndFingerprint(UUID tenantId, String fingerprint);

    @Modifying
    @Query("DELETE FROM AlertRecord a WHERE a.receivedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
