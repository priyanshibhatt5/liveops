package com.liveops.modules.telemetry;

import com.liveops.modules.telemetry.ServiceLog.LogLevel;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ServiceLogRepository extends JpaRepository<ServiceLog, UUID> {

    List<ServiceLog> findByTenantIdAndServiceIdAndLoggedAtBetweenOrderByLoggedAtDesc(
            UUID tenantId, UUID serviceId, Instant from, Instant to, Pageable pageable);

    List<ServiceLog> findByTenantIdAndServiceIdAndLevelAndLoggedAtBetweenOrderByLoggedAtDesc(
            UUID tenantId, UUID serviceId, LogLevel level, Instant from, Instant to, Pageable pageable);

    @Modifying
    @Query("DELETE FROM ServiceLog l WHERE l.ingestedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
