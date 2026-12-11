CREATE TABLE failure_scenarios (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    source_incident_id UUID REFERENCES incidents(id) ON DELETE SET NULL,
    target_service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    failure_type VARCHAR(48) NOT NULL,
    target_environment VARCHAR(40) NOT NULL,
    status VARCHAR(32) NOT NULL,
    latest_version INTEGER NOT NULL DEFAULT 1,
    verified_version INTEGER,
    verified_at TIMESTAMP WITH TIME ZONE,
    last_execution_id UUID,
    last_outcome VARCHAR(48),
    failure_signature VARCHAR(200),
    historical_incident_ids_json TEXT NOT NULL DEFAULT '[]',
    cloned_from_scenario_id UUID REFERENCES failure_scenarios(id) ON DELETE SET NULL,
    reuse_count INTEGER NOT NULL DEFAULT 0,
    created_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    reviewed_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    review_comment VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_failure_scenarios_tenant_status
    ON failure_scenarios(tenant_id, status, updated_at DESC);

CREATE INDEX idx_failure_scenarios_tenant_service
    ON failure_scenarios(tenant_id, target_service_id, updated_at DESC);

CREATE INDEX idx_failure_scenarios_tenant_incident
    ON failure_scenarios(tenant_id, source_incident_id);

CREATE TABLE failure_scenario_versions (
    id UUID PRIMARY KEY,
    scenario_id UUID NOT NULL REFERENCES failure_scenarios(id) ON DELETE CASCADE,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    version_number INTEGER NOT NULL,
    title VARCHAR(200) NOT NULL,
    description TEXT,
    target_service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    target_environment VARCHAR(40) NOT NULL,
    failure_type VARCHAR(48) NOT NULL,
    allowlisted_action VARCHAR(80) NOT NULL,
    preconditions_json TEXT NOT NULL,
    fault_parameters_json TEXT NOT NULL,
    expected_system_behaviour TEXT NOT NULL,
    expected_recovery_behaviour TEXT NOT NULL,
    resource_limits_json TEXT NOT NULL,
    timeout_seconds INTEGER NOT NULL,
    cleanup_procedure TEXT NOT NULL,
    verification_criteria_json TEXT NOT NULL,
    selected_metrics_json TEXT NOT NULL DEFAULT '[]',
    selected_events_json TEXT NOT NULL DEFAULT '[]',
    historical_incident_ids_json TEXT NOT NULL DEFAULT '[]',
    failure_signature VARCHAR(200),
    generation_source VARCHAR(48) NOT NULL,
    change_summary VARCHAR(500),
    created_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_scenario_version_number UNIQUE (scenario_id, version_number)
);

CREATE INDEX idx_scenario_versions_tenant_scenario
    ON failure_scenario_versions(tenant_id, scenario_id, version_number DESC);

CREATE TABLE experiment_executions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    scenario_id UUID NOT NULL REFERENCES failure_scenarios(id) ON DELETE CASCADE,
    scenario_version_id UUID NOT NULL REFERENCES failure_scenario_versions(id) ON DELETE CASCADE,
    version_number INTEGER NOT NULL,
    target_service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    target_environment VARCHAR(40) NOT NULL,
    target_base_url VARCHAR(500) NOT NULL,
    failure_type VARCHAR(48) NOT NULL,
    status VARCHAR(32) NOT NULL,
    outcome VARCHAR(48),
    failure_reproduced BOOLEAN NOT NULL DEFAULT FALSE,
    recovery_verified BOOLEAN NOT NULL DEFAULT FALSE,
    cleanup_verified BOOLEAN NOT NULL DEFAULT FALSE,
    started_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    cancelled_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    duration_ms BIGINT,
    before_metrics_json TEXT,
    during_metrics_json TEXT,
    after_metrics_json TEXT,
    metrics_delta_json TEXT,
    criteria_evaluation_json TEXT,
    execution_logs_json TEXT NOT NULL DEFAULT '[]',
    evidence_summary TEXT,
    error_message VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_experiment_exec_tenant_scenario
    ON experiment_executions(tenant_id, scenario_id, started_at DESC);

CREATE INDEX idx_experiment_exec_tenant_status
    ON experiment_executions(tenant_id, status, started_at DESC);
