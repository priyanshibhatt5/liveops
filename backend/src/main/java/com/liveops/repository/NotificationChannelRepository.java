package com.liveops.repository;

import com.liveops.domain.NotificationChannelEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationChannelRepository extends JpaRepository<NotificationChannelEntity, UUID> {
    List<NotificationChannelEntity> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    List<NotificationChannelEntity> findByTenantIdAndEnabledTrue(UUID tenantId);
    Optional<NotificationChannelEntity> findByIdAndTenantId(UUID id, UUID tenantId);
}
