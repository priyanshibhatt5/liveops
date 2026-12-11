package com.liveops.modules.experiments;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FailureScenarioRepository extends JpaRepository<FailureScenario, UUID> {

    List<FailureScenario> findByTenantIdOrderByUpdatedAtDesc(UUID tenantId);

    List<FailureScenario> findByTenantIdAndStatusOrderByUpdatedAtDesc(UUID tenantId, ScenarioStatus status);

    List<FailureScenario> findByTenantIdAndTargetServiceIdOrderByUpdatedAtDesc(UUID tenantId, UUID targetServiceId);

    List<FailureScenario> findByTenantIdAndSourceIncidentIdOrderByUpdatedAtDesc(UUID tenantId, UUID sourceIncidentId);

    Optional<FailureScenario> findByIdAndTenantId(UUID id, UUID tenantId);
}
