package com.liveops.modules.experiments;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExperimentExecutionRepository extends JpaRepository<ExperimentExecution, UUID> {

    Optional<ExperimentExecution> findByIdAndTenantId(UUID id, UUID tenantId);

    List<ExperimentExecution> findByTenantIdOrderByStartedAtDesc(UUID tenantId, Pageable pageable);

    List<ExperimentExecution> findByTenantIdAndScenarioIdOrderByStartedAtDesc(
            UUID tenantId, UUID scenarioId, Pageable pageable);
}
