ALTER TABLE incidents ADD COLUMN ack_due_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE incidents ADD COLUMN resolve_due_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE incidents ADD COLUMN escalated BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE incidents ADD COLUMN escalated_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE incidents ADD COLUMN sla_breached BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE incidents ADD COLUMN sla_breached_at TIMESTAMP WITH TIME ZONE;

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    topic VARCHAR(120) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(24) NOT NULL,
    retry_count INTEGER NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_outbox_pending ON outbox_events(status, next_retry_at);
CREATE INDEX idx_outbox_tenant_time ON outbox_events(tenant_id, created_at DESC);

CREATE TABLE escalation_policies (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    ack_timeout_minutes INTEGER NOT NULL,
    resolve_sla_minutes INTEGER NOT NULL,
    escalate_to_user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    webhook_url VARCHAR(500),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_escalation_tenant ON escalation_policies(tenant_id, enabled);

CREATE TABLE notification_logs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    channel VARCHAR(32) NOT NULL,
    target VARCHAR(500) NOT NULL,
    status VARCHAR(24) NOT NULL,
    detail VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_notification_incident ON notification_logs(incident_id, created_at DESC);

CREATE TABLE service_dependencies (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    source_service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    depends_on_service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_service_dep UNIQUE (source_service_id, depends_on_service_id)
);

CREATE INDEX idx_service_dep_tenant ON service_dependencies(tenant_id);
