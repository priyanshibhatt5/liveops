CREATE TABLE tenants (
    id UUID PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    slug VARCHAR(120) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE users (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    email VARCHAR(180) NOT NULL UNIQUE,
    full_name VARCHAR(120) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_users_tenant ON users(tenant_id);

CREATE TABLE monitored_services (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    service_key VARCHAR(120) NOT NULL UNIQUE,
    health_url VARCHAR(500) NOT NULL,
    check_interval_seconds INTEGER NOT NULL,
    failure_threshold INTEGER NOT NULL,
    consecutive_failures INTEGER NOT NULL DEFAULT 0,
    current_status VARCHAR(32) NOT NULL,
    last_checked_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(500),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_services_tenant ON monitored_services(tenant_id);

CREATE TABLE health_check_logs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    healthy BOOLEAN NOT NULL,
    status_code INTEGER,
    latency_ms BIGINT NOT NULL,
    message VARCHAR(500),
    checked_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_health_logs_service_time ON health_check_logs(service_id, checked_at DESC);

CREATE TABLE incidents (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    title VARCHAR(200) NOT NULL,
    description TEXT,
    severity VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    source VARCHAR(32) NOT NULL,
    fingerprint VARCHAR(200),
    assigned_to_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    alert_count INTEGER NOT NULL DEFAULT 1,
    acknowledged_at TIMESTAMP WITH TIME ZONE,
    resolved_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_incidents_tenant_status ON incidents(tenant_id, status, updated_at DESC);
CREATE INDEX idx_incidents_dedup ON incidents(tenant_id, fingerprint, status);

CREATE TABLE incident_events (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    actor_id UUID REFERENCES users(id) ON DELETE SET NULL,
    actor_name VARCHAR(120) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    message TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_incident_events_incident_time ON incident_events(incident_id, created_at ASC);
