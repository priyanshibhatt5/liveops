ALTER TABLE incidents ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE incidents ADD COLUMN group_key VARCHAR(200);
ALTER TABLE incidents ADD COLUMN investigating_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE incidents ADD COLUMN reopened_count INTEGER NOT NULL DEFAULT 0;
ALTER TABLE incidents ADD COLUMN last_reopened_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_incidents_tenant_group_status
    ON incidents(tenant_id, service_id, group_key, status, updated_at DESC);

ALTER TABLE alert_records ADD COLUMN group_key VARCHAR(200);
CREATE INDEX idx_alerts_tenant_group_time
    ON alert_records(tenant_id, group_key, received_at DESC);

CREATE TABLE dead_letter_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    outbox_event_id UUID,
    topic VARCHAR(120) NOT NULL,
    aggregate_id UUID,
    event_type VARCHAR(64) NOT NULL,
    payload TEXT NOT NULL,
    failure_reason VARCHAR(500),
    retry_count INTEGER NOT NULL DEFAULT 0,
    replayed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_dlq_tenant_time ON dead_letter_events(tenant_id, created_at DESC);
