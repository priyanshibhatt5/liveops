CREATE TABLE incident_intelligence_snapshots (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    fingerprint_hash VARCHAR(64) NOT NULL,
    normalized_signature TEXT NOT NULL,
    model_version VARCHAR(64) NOT NULL,
    fallback_used BOOLEAN NOT NULL DEFAULT FALSE,
    insufficient_data BOOLEAN NOT NULL DEFAULT FALSE,
    recurrence_risk_score DOUBLE PRECISION,
    recurrence_risk_band VARCHAR(32) NOT NULL,
    summary_json TEXT NOT NULL,
    computed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_intelligence_tenant_incident UNIQUE (tenant_id, incident_id)
);

CREATE INDEX idx_intelligence_tenant_computed
    ON incident_intelligence_snapshots(tenant_id, computed_at DESC);

CREATE INDEX idx_intelligence_tenant_fingerprint
    ON incident_intelligence_snapshots(tenant_id, fingerprint_hash);

CREATE TABLE incident_similarity_feedback (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    similar_incident_id UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    helpful BOOLEAN NOT NULL,
    note VARCHAR(500),
    submitted_by_id UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_similarity_feedback_pair UNIQUE (tenant_id, incident_id, similar_incident_id)
);

CREATE INDEX idx_similarity_feedback_tenant_incident
    ON incident_similarity_feedback(tenant_id, incident_id, created_at DESC);
