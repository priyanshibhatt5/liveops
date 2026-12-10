package com.liveops.repository;

import com.liveops.domain.GitHubActivity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface GitHubActivityRepository extends JpaRepository<GitHubActivity, UUID> {
    List<GitHubActivity> findTop20ByServiceIdAndTenantIdOrderByOccurredAtDesc(UUID serviceId, UUID tenantId);
    List<GitHubActivity> findTop30ByTenantIdOrderByOccurredAtDesc(UUID tenantId);
}
