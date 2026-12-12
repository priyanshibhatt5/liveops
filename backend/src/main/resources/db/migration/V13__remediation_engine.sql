ALTER TABLE runbooks ADD COLUMN action_type VARCHAR(48) NOT NULL DEFAULT 'DIAGNOSTIC_HEALTH_CHECK';
ALTER TABLE runbooks ADD COLUMN input_schema_json TEXT NOT NULL DEFAULT '{}';
ALTER TABLE runbooks ADD COLUMN default_parameters_json TEXT NOT NULL DEFAULT '{}';
ALTER TABLE runbooks ADD COLUMN requires_approval BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE runbooks ADD COLUMN timeout_seconds INTEGER NOT NULL DEFAULT 30;
ALTER TABLE runbooks ADD COLUMN max_retries INTEGER NOT NULL DEFAULT 1;
ALTER TABLE runbooks ADD COLUMN rollback_action_type VARCHAR(48);
ALTER TABLE runbooks ADD COLUMN allow_production BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE remediation_executions (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    runbook_id UUID REFERENCES runbooks(id) ON DELETE SET NULL,
    incident_id UUID REFERENCES incidents(id) ON DELETE SET NULL,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    action_type VARCHAR(48) NOT NULL,
    target_component VARCHAR(80) NOT NULL,
    target_base_url VARCHAR(500) NOT NULL,
    input_parameters_json TEXT NOT NULL DEFAULT '{}',
    requires_approval BOOLEAN NOT NULL DEFAULT TRUE,
    status VARCHAR(32) NOT NULL,
    requested_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    requested_by_email VARCHAR(160),
    approved_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    approved_by_email VARCHAR(160),
    approval_comment VARCHAR(500),
    approved_at TIMESTAMP WITH TIME ZONE,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_retries INTEGER NOT NULL DEFAULT 1,
    timeout_seconds INTEGER NOT NULL DEFAULT 30,
    command_succeeded BOOLEAN NOT NULL DEFAULT FALSE,
    recovery_verified BOOLEAN NOT NULL DEFAULT FALSE,
    rollback_supported BOOLEAN NOT NULL DEFAULT FALSE,
    rollback_executed BOOLEAN NOT NULL DEFAULT FALSE,
    rollback_state_json TEXT,
    before_health_json TEXT,
    after_health_json TEXT,
    execution_logs_json TEXT NOT NULL DEFAULT '[]',
    result_summary TEXT,
    error_message VARCHAR(1000),
    started_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    duration_ms BIGINT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_remediation_tenant_created
    ON remediation_executions(tenant_id, created_at DESC);

CREATE INDEX idx_remediation_tenant_incident
    ON remediation_executions(tenant_id, incident_id, created_at DESC);

CREATE INDEX idx_remediation_tenant_action
    ON remediation_executions(tenant_id, action_type, status);
