package com.liveops.modules.anomaly;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AnomalyDetectionRepository extends JpaRepository<AnomalyDetection, UUID> {

    List<AnomalyDetection> findByTenantIdAndServiceIdOrderByDetectedAtDesc(
            UUID tenantId, UUID serviceId, Pageable pageable);

    List<AnomalyDetection> findByTenantIdAndDetectedAtBetweenOrderByDetectedAtDesc(
            UUID tenantId, Instant from, Instant to);

    @Modifying
    @Query("DELETE FROM AnomalyDetection a WHERE a.detectedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
