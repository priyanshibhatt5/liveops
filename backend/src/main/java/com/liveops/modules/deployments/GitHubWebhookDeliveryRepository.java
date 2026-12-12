package com.liveops.modules.deployments;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GitHubWebhookDeliveryRepository extends JpaRepository<GitHubWebhookDelivery, UUID> {
    Optional<GitHubWebhookDelivery> findByTenantIdAndDeliveryId(UUID tenantId, String deliveryId);
    List<GitHubWebhookDelivery> findByTenantIdOrderByReceivedAtDesc(UUID tenantId, Pageable pageable);
}
