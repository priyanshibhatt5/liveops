package com.liveops.modules.deployments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface GitHubConnectionRepository extends JpaRepository<GitHubConnection, UUID> {
    List<GitHubConnection> findByTenantIdOrderByUpdatedAtDesc(UUID tenantId);
    Optional<GitHubConnection> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<GitHubConnection> findByTenantIdAndRepoFullNameIgnoreCase(UUID tenantId, String repoFullName);
    Optional<GitHubConnection> findFirstByTenantIdAndServiceIdOrderByUpdatedAtDesc(UUID tenantId, UUID serviceId);
}
