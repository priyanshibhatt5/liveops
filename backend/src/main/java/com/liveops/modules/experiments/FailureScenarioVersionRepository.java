package com.liveops.modules.experiments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FailureScenarioVersionRepository extends JpaRepository<FailureScenarioVersion, UUID> {

    List<FailureScenarioVersion> findByScenarioIdAndTenantIdOrderByVersionNumberDesc(UUID scenarioId, UUID tenantId);

    Optional<FailureScenarioVersion> findByScenarioIdAndTenantIdAndVersionNumber(
            UUID scenarioId, UUID tenantId, int versionNumber);

    Optional<FailureScenarioVersion> findByIdAndTenantId(UUID id, UUID tenantId);
}
