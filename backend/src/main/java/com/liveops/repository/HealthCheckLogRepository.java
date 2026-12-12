package com.liveops.repository;

import com.liveops.domain.HealthCheckLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface HealthCheckLogRepository extends JpaRepository<HealthCheckLog, UUID> {
    List<HealthCheckLog> findTop30ByServiceIdAndTenantIdOrderByCheckedAtDesc(UUID serviceId, UUID tenantId);
    List<HealthCheckLog> findByTenantIdAndCheckedAtBetweenOrderByCheckedAtDesc(
            UUID tenantId, java.time.Instant from, java.time.Instant to);
    long countByTenantId(UUID tenantId);
    long countByTenantIdAndHealthyTrue(UUID tenantId);
}
