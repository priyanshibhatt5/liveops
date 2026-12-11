ALTER TABLE incident_events ADD COLUMN client_message_id VARCHAR(120);
ALTER TABLE incident_events ADD COLUMN metadata_json TEXT;

CREATE UNIQUE INDEX uq_incident_events_client_msg
    ON incident_events(tenant_id, incident_id, client_message_id);

CREATE INDEX idx_incident_events_tenant_inc_after
    ON incident_events(incident_id, tenant_id, created_at ASC);

CREATE TABLE incident_shared_notes (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    content TEXT NOT NULL,
    updated_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by_name VARCHAR(120) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_shared_notes_tenant_incident UNIQUE (tenant_id, incident_id)
);
