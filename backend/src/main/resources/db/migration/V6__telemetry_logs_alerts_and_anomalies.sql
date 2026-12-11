CREATE TABLE metric_samples (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    application_id UUID NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    metric_name VARCHAR(120) NOT NULL,
    metric_value DOUBLE PRECISION NOT NULL,
    unit VARCHAR(32) NOT NULL,
    labels_json TEXT,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ingested_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_metrics_tenant_service_time ON metric_samples(tenant_id, service_id, recorded_at DESC);
CREATE INDEX idx_metrics_service_name_time ON metric_samples(service_id, metric_name, recorded_at DESC);
CREATE INDEX idx_metrics_ingested_at ON metric_samples(ingested_at);

CREATE TABLE service_logs (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    application_id UUID NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    level VARCHAR(16) NOT NULL,
    message TEXT NOT NULL,
    trace_id VARCHAR(128),
    span_id VARCHAR(64),
    attributes_json TEXT,
    logged_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ingested_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_service_log_level CHECK (level IN ('TRACE', 'DEBUG', 'INFO', 'WARN', 'ERROR', 'FATAL'))
);

CREATE INDEX idx_logs_tenant_service_time ON service_logs(tenant_id, service_id, logged_at DESC);
CREATE INDEX idx_logs_tenant_level_time ON service_logs(tenant_id, level, logged_at DESC);
CREATE INDEX idx_logs_ingested_at ON service_logs(ingested_at);

CREATE TABLE alert_records (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    application_id UUID REFERENCES applications(id) ON DELETE SET NULL,
    service_id UUID REFERENCES monitored_services(id) ON DELETE CASCADE,
    incident_id UUID REFERENCES incidents(id) ON DELETE SET NULL,
    idempotency_key VARCHAR(160) NOT NULL,
    fingerprint VARCHAR(200) NOT NULL,
    source VARCHAR(40) NOT NULL,
    status VARCHAR(24) NOT NULL,
    severity VARCHAR(24) NOT NULL,
    alert_name VARCHAR(160) NOT NULL,
    summary VARCHAR(500),
    description TEXT,
    labels_json TEXT,
    annotations_json TEXT,
    generator_url VARCHAR(500),
    starts_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ends_at TIMESTAMP WITH TIME ZONE,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_alert_tenant_idempotency UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT chk_alert_status CHECK (status IN ('FIRING', 'RESOLVED'))
);

CREATE INDEX idx_alerts_tenant_service_time ON alert_records(tenant_id, service_id, received_at DESC);
CREATE INDEX idx_alerts_tenant_fp_status ON alert_records(tenant_id, fingerprint, status);
CREATE INDEX idx_alerts_received_at ON alert_records(received_at);

CREATE TABLE anomaly_detections (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    application_id UUID NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
    service_id UUID NOT NULL REFERENCES monitored_services(id) ON DELETE CASCADE,
    metric_name VARCHAR(120) NOT NULL,
    anomaly_score DOUBLE PRECISION NOT NULL,
    is_anomaly BOOLEAN NOT NULL,
    confidence DOUBLE PRECISION NOT NULL,
    detector_type VARCHAR(40) NOT NULL,
    model_version VARCHAR(40) NOT NULL,
    contributing_features_json TEXT,
    fallback_used BOOLEAN NOT NULL DEFAULT TRUE,
    detected_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_anomaly_tenant_service_time ON anomaly_detections(tenant_id, service_id, detected_at DESC);
CREATE INDEX idx_anomaly_detected_at ON anomaly_detections(detected_at);
