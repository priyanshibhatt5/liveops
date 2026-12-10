ALTER TABLE monitored_services ADD COLUMN github_repo VARCHAR(160);
ALTER TABLE monitored_services ADD COLUMN github_webhook_secret VARCHAR(160);

CREATE TABLE github_activities (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    event_type VARCHAR(32) NOT NULL,
    repo_name VARCHAR(160) NOT NULL,
    actor VARCHAR(120) NOT NULL,
    title VARCHAR(255) NOT NULL,
    ref_or_sha VARCHAR(120),
    url VARCHAR(500),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_github_service_time ON github_activities(service_id, occurred_at DESC);

CREATE TABLE runbooks (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    title VARCHAR(160) NOT NULL,
    markdown_steps TEXT NOT NULL,
    action_label VARCHAR(80),
    action_webhook_url VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_runbooks_tenant ON runbooks(tenant_id, created_at DESC);

CREATE TABLE notification_channels (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    channel_type VARCHAR(32) NOT NULL,
    target VARCHAR(500) NOT NULL,
    min_severity VARCHAR(32) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_notif_channels_tenant ON notification_channels(tenant_id, enabled);
