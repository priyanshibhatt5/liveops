package com.liveops.repository;

import com.liveops.domain.MonitoredService;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MonitoredServiceRepository extends JpaRepository<MonitoredService, UUID> {
    List<MonitoredService> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<MonitoredService> findByTenantIdAndApplicationIdOrderByCreatedAtDesc(UUID tenantId, UUID applicationId);
    Optional<MonitoredService> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<MonitoredService> findByServiceKey(String serviceKey);
    Optional<MonitoredService> findByTenantIdAndApplicationIdAndServiceKey(UUID tenantId, UUID applicationId, String serviceKey);
    Optional<MonitoredService> findByTenantIdAndApplicationIdAndNameIgnoreCase(UUID tenantId, UUID applicationId, String name);
    List<MonitoredService> findByEnabledTrue();
}
