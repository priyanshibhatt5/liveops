# LiveOps — Database Design

All tables enforce **shared-database, shared-schema multi-tenancy** via a non-null `tenant_id` column referencing `tenants(id)` (except `tenants` itself). Migrations are managed exclusively with **Flyway** and work identically on **PostgreSQL 16** and **H2 (`MODE=PostgreSQL`)**.

---

## 1. Entity-Relationship Overview

```mermaid
erDiagram
    tenants ||--o{ users : "has"
    tenants ||--o{ applications : "owns"
    applications ||--o{ monitored_services : "contains"
    applications ||--o{ ingestion_api_keys : "authenticates"
    monitored_services ||--o{ health_check_logs : "records"
    monitored_services ||--o{ metric_samples : "emits"
    monitored_services ||--o{ service_dependencies : "links"
    monitored_services ||--o{ incidents : "triggers"
    incidents ||--o{ incident_events : "logs"
    incidents ||--o{ remediation_executions : "remediates"
    incidents ||--o{ failure_scenarios : "generates"
    failure_scenarios ||--o{ experiment_runs : "verifies"
    deployments ||--o{ experiment_runs : "evaluates"
```

---

## 2. Implemented Tables (`V1`–`V3`)

| Migration | Table | Primary Key | Foreign Keys | Key Indexes & Unique Constraints |
|---|---|---|---|---|
| `V1` | `tenants` | `id (UUID)` | — | `UNIQUE (slug)` |
| `V1` | `users` | `id (UUID)` | `tenant_id -> tenants(id)` | `UNIQUE (email)`, `idx_users_tenant (tenant_id)` |
| `V1` | `monitored_services` | `id (UUID)` | `tenant_id -> tenants(id)` | `UNIQUE (service_key)`, `idx_services_tenant (tenant_id)` |
| `V1` | `health_check_logs` | `id (UUID)` | `tenant_id`, `service_id -> monitored_services(id)` | `idx_health_logs_service_time (service_id, checked_at DESC)` |
| `V1` | `incidents` | `id (UUID)` | `tenant_id`, `service_id`, `assigned_to_id`, `created_by_id` | `idx_incidents_tenant_status (tenant_id, status, updated_at DESC)`, `idx_incidents_dedup (tenant_id, fingerprint, status)` |
| `V1` | `incident_events` | `id (UUID)` | `tenant_id`, `incident_id -> incidents(id)`, `actor_id` | `idx_incident_events_incident_time (incident_id, created_at ASC)` |
| `V2` | `outbox_events` | `id (UUID)` | `tenant_id -> tenants(id)` | `idx_outbox_pending (status, next_retry_at)`, `idx_outbox_tenant_time (tenant_id, created_at DESC)` |
| `V2` | `escalation_policies` | `id (UUID)` | `tenant_id`, `escalate_to_user_id -> users(id)` | `idx_escalation_tenant (tenant_id, enabled)` |
| `V2` | `notification_logs` | `id (UUID)` | `tenant_id`, `incident_id -> incidents(id)` | `idx_notification_incident (incident_id, created_at DESC)` |
| `V2` | `service_dependencies` | `id (UUID)` | `tenant_id`, `source_service_id`, `depends_on_service_id` | `UNIQUE (source_service_id, depends_on_service_id)`, `idx_service_dep_tenant (tenant_id)` |
| `V3` | `github_activities` | `id (UUID)` | `tenant_id`, `service_id -> monitored_services(id)` | `idx_github_service_time (service_id, occurred_at DESC)` |
| `V3` | `runbooks` | `id (UUID)` | `tenant_id`, `service_id -> monitored_services(id)` | `idx_runbooks_tenant (tenant_id, created_at DESC)` |
| `V3` | `notification_channels` | `id (UUID)` | `tenant_id -> tenants(id)` | `idx_notif_channels_tenant (tenant_id, enabled)` |

---

## 3. Planned Tables (`V4`–`V6` in Subsequent Phases)

### `V4` — Applications, Teams, API Keys & Audit Logs
* `teams (id PK, tenant_id FK, name, created_at)` — `UNIQUE (tenant_id, name)`
* `team_members (id PK, tenant_id FK, team_id FK, user_id FK, role, created_at)` — `UNIQUE (team_id, user_id)`
* `applications (id PK, tenant_id FK, name, slug, environment, repo_url, owner_team_id FK, created_at)` — `UNIQUE (tenant_id, slug)`
* `monitored_services` altered: nullable `application_id FK -> applications(id)`
* `ingestion_api_keys (id PK, tenant_id FK, application_id FK, name, key_prefix, key_hash, active, last_used_at, revoked_at, created_at)` — `UNIQUE (key_prefix)`, `idx_apikey_hash (key_hash)`
* `audit_logs (id PK, tenant_id FK, actor_id, actor_email, action, resource_type, resource_id, detail_json, correlation_id, created_at)` — `idx_audit_tenant_time (tenant_id, created_at DESC)`

### `V5` — Telemetry, Logs, Alerts & Anomaly Detection
* `metric_samples (id PK, tenant_id FK, service_id FK, latency_p95_ms, error_rate, request_rate, db_pool_usage_pct, queue_depth, cpu_pct, recorded_at)` — `idx_metrics_service_time (service_id, recorded_at DESC)`
* `service_logs (id PK, tenant_id FK, service_id FK, level, message, trace_id, metadata_json, logged_at)` — `idx_logs_service_time (service_id, logged_at DESC)`
* `alert_records (id PK, tenant_id FK, service_id FK, incident_id FK, idempotency_key, fingerprint, source, severity, title, payload_json, received_at)` — `UNIQUE (tenant_id, idempotency_key)`
* `anomaly_detections (id PK, tenant_id FK, service_id FK, score, is_anomaly, confidence, model_version, contributing_features_json, fallback_used, detected_at)` — `idx_anomaly_service_time (service_id, detected_at DESC)`

### `V6` — Closed-Loop Remediation, Regression & Deployment Intelligence
* `incident_similarity_feedback (id PK, tenant_id FK, incident_id FK, matched_incident_id FK, helpful BOOLEAN, reviewer_id FK, created_at)`
* `remediation_executions (id PK, tenant_id FK, incident_id FK, runbook_id FK, action_key, status, requested_by_id FK, approved_by_id FK, pre_health_snapshot_json, post_health_snapshot_json, verified_healthy BOOLEAN, error_message, requested_at, completed_at)`
* `failure_scenarios (id PK, tenant_id FK, service_id FK, source_incident_id FK, title, fault_type, parameters_json, expected_assertion, status, verified BOOLEAN, created_by_id FK, approved_by_id FK, created_at, updated_at)`
* `experiment_runs (id PK, tenant_id FK, scenario_id FK, deployment_id FK, target_url, status, reproduced_failure BOOLEAN, peak_latency_ms, peak_error_rate, evidence_json, started_at, finished_at)`
* `deployments (id PK, tenant_id FK, application_id FK, service_id FK, version_tag, commit_sha, changed_files_json, risk_score, decision, decision_reasons_json, policy_id FK, created_by_id FK, created_at)`
* `deployment_policies (id PK, tenant_id FK, name, warn_risk_threshold, block_risk_threshold, require_regression_pass BOOLEAN, enabled BOOLEAN, created_at)`
