CREATE TABLE github_connections (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE CASCADE,
    repo_full_name VARCHAR(160) NOT NULL,
    auth_mode VARCHAR(32) NOT NULL,
    oauth_client_id VARCHAR(120),
    installation_id VARCHAR(80),
    access_token_encrypted TEXT,
    token_hint VARCHAR(32),
    webhook_secret VARCHAR(160),
    granted_scopes VARCHAR(300) NOT NULL DEFAULT '',
    permission_status VARCHAR(32) NOT NULL,
    default_branch VARCHAR(80) NOT NULL DEFAULT 'main',
    last_verified_at TIMESTAMP WITH TIME ZONE,
    created_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_github_conn_tenant_repo UNIQUE (tenant_id, repo_full_name)
);

CREATE INDEX idx_github_conn_tenant_service
    ON github_connections(tenant_id, service_id);

CREATE TABLE github_webhook_deliveries (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    delivery_id VARCHAR(160) NOT NULL,
    event_type VARCHAR(48) NOT NULL,
    repo_full_name VARCHAR(160) NOT NULL,
    signature_valid BOOLEAN NOT NULL,
    payload_summary VARCHAR(500),
    received_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_github_delivery_tenant_id UNIQUE (tenant_id, delivery_id)
);

CREATE INDEX idx_github_delivery_tenant_time
    ON github_webhook_deliveries(tenant_id, received_at DESC);

CREATE TABLE deployment_policies (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    warn_risk_threshold DOUBLE PRECISION NOT NULL DEFAULT 35.0,
    block_risk_threshold DOUBLE PRECISION NOT NULL DEFAULT 70.0,
    require_regression_execution BOOLEAN NOT NULL DEFAULT TRUE,
    block_on_failed_experiment BOOLEAN NOT NULL DEFAULT TRUE,
    warn_on_missing_history BOOLEAN NOT NULL DEFAULT TRUE,
    warn_on_incomplete_github_perms BOOLEAN NOT NULL DEFAULT TRUE,
    auto_execute_verified_scenarios BOOLEAN NOT NULL DEFAULT TRUE,
    max_experiments_per_release INTEGER NOT NULL DEFAULT 3,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_deployment_policies_tenant
    ON deployment_policies(tenant_id, service_id, enabled);

CREATE TABLE deployment_assessments (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    github_connection_id UUID REFERENCES github_connections(id) ON DELETE SET NULL,
    policy_id UUID REFERENCES deployment_policies(id) ON DELETE SET NULL,
    event_source VARCHAR(32) NOT NULL,
    repo_full_name VARCHAR(160),
    pr_number INTEGER,
    commit_sha VARCHAR(120),
    release_tag VARCHAR(120),
    target_environment VARCHAR(40) NOT NULL,
    changed_files_json TEXT NOT NULL DEFAULT '[]',
    changed_components_json TEXT NOT NULL DEFAULT '[]',
    config_changes_json TEXT NOT NULL DEFAULT '[]',
    matched_incidents_json TEXT NOT NULL DEFAULT '[]',
    selected_scenario_ids_json TEXT NOT NULL DEFAULT '[]',
    experiment_results_json TEXT NOT NULL DEFAULT '[]',
    measured_metrics_json TEXT NOT NULL DEFAULT '[]',
    experiments_actually_executed BOOLEAN NOT NULL DEFAULT FALSE,
    risk_score DOUBLE PRECISION NOT NULL,
    ml_risk_score DOUBLE PRECISION,
    decision VARCHAR(24) NOT NULL,
    risk_factors_json TEXT NOT NULL DEFAULT '[]',
    policy_applied_json TEXT NOT NULL DEFAULT '{}',
    evidence_explanation TEXT NOT NULL,
    missing_historical_data BOOLEAN NOT NULL DEFAULT FALSE,
    github_permissions_complete BOOLEAN NOT NULL DEFAULT TRUE,
    triggered_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_deployment_assess_tenant_time
    ON deployment_assessments(tenant_id, created_at DESC);

CREATE INDEX idx_deployment_assess_tenant_service
    ON deployment_assessments(tenant_id, service_id, created_at DESC);
