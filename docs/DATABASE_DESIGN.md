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

## 2. Implemented Tables (`V1`–`V13`)

| Migration | Table | Primary Key | Foreign Keys | Key Indexes & Unique Constraints |
|---|---|---|---|---|
| `V1` | `tenants` | `id (UUID)` | — | `UNIQUE (slug)` |
| `V1` | `users` | `id (UUID)` | `tenant_id -> tenants(id)` | `UNIQUE (email)`, `idx_users_tenant (tenant_id)` |
| `V1` | `monitored_services` | `id (UUID)` | `tenant_id -> tenants(id)`, `application_id -> applications(id)` | `UNIQUE (service_key)`, `idx_services_tenant (tenant_id)`, `idx_services_app (application_id)` |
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
| `V4` | `teams` | `id (UUID)` | `tenant_id -> tenants(id)` | `UNIQUE (tenant_id, name)` |
| `V4` | `team_members` | `id (UUID)` | `tenant_id`, `team_id -> teams(id)`, `user_id -> users(id)` | `UNIQUE (team_id, user_id)` |
| `V4` | `applications` | `id (UUID)` | `tenant_id`, `owner_team_id -> teams(id)` | `UNIQUE (tenant_id, slug)` |
| `V4` | `ingestion_api_keys` | `id (UUID)` | `tenant_id`, `application_id -> applications(id)` | `UNIQUE (key_prefix)`, `idx_apikey_hash (key_hash)` |
| `V4` | `audit_logs` | `id (UUID)` | `tenant_id -> tenants(id)` | `idx_audit_tenant_time (tenant_id, created_at DESC)` |
| `V5` | `refresh_tokens` | `id (UUID)` | `tenant_id -> tenants(id)`, `user_id -> users(id)` | `UNIQUE (token_hash)`, `idx_refresh_user (user_id, revoked_at)` |
| `V5` | `users` (role update) | — | — | Migrates `RESPONDER` -> `ENGINEER`; active roles: `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, `VIEWER` |
| `V6` | `metric_samples` | `id (UUID)` | `tenant_id`, `application_id`, `service_id -> monitored_services(id)` | `idx_metrics_tenant_service_time (tenant_id, service_id, recorded_at DESC)`, `idx_metrics_service_name_time`, `idx_metrics_ingested_at` |
| `V6` | `service_logs` | `id (UUID)` | `tenant_id`, `application_id`, `service_id -> monitored_services(id)` | `chk_service_log_level`, `idx_logs_tenant_service_time`, `idx_logs_tenant_level_time`, `idx_logs_ingested_at` |
| `V6` | `alert_records` | `id (UUID)` | `tenant_id`, `application_id`, `service_id`, `incident_id` | `UNIQUE (tenant_id, idempotency_key)`, `chk_alert_status`, `idx_alerts_tenant_service_time`, `idx_alerts_tenant_fp_status`, `idx_alerts_received_at` |
| `V6` | `anomaly_detections` | `id (UUID)` | `tenant_id`, `application_id`, `service_id -> monitored_services(id)` | `idx_anomaly_tenant_service_time`, `idx_anomaly_detected_at` |
| `V7` | `monitored_services` (metadata & OTel/Prom) | — | — | Adds `tier`, `runtime`, `version_tag`, `prometheus_scrape_url`, `metadata_json` |
| `V8` | `incidents` & `alert_records` (lifecycle & grouping) | — | — | Adds `@Version`, `group_key`, `investigating_at`, `reopened_count`, `last_reopened_at`, `idx_incidents_tenant_group_status`, `idx_alerts_tenant_group_time` |
| `V8` | `dead_letter_events` | `id (UUID)` | `tenant_id -> tenants(id)` | Stores exhausted outbox/Kafka failures + replay tracking (`replayed_at`), `idx_dlq_tenant_time` |
| `V9` | `incident_intelligence_snapshots` | `id (UUID)` | `tenant_id -> tenants(id)`, `incident_id -> incidents(id)` | `UNIQUE (tenant_id, incident_id)`, `idx_intelligence_tenant_computed`, `idx_intelligence_tenant_fingerprint`; stores ML/fallback fingerprint, risk band & full JSON snapshot |
| `V9` | `incident_similarity_feedback` | `id (UUID)` | `tenant_id -> tenants(id)`, `incident_id`, `similar_incident_id`, `submitted_by_id -> users(id)` | `UNIQUE (tenant_id, incident_id, similar_incident_id)`, `idx_similarity_feedback_tenant_incident` |
| `V10` | `incident_events` (idempotent room events) | — | — | Adds `client_message_id`, `metadata_json`, `UNIQUE (tenant_id, incident_id, client_message_id)`, `idx_incident_events_tenant_inc_after` |
| `V10` | `incident_shared_notes` | `id (UUID)` | `tenant_id -> tenants(id)`, `incident_id -> incidents(id)`, `updated_by_id -> users(id)` | `UNIQUE (tenant_id, incident_id)`, `@Version` optimistic locking for concurrent shared notes |
| `V11` | `failure_scenarios` | `id (UUID)` | `tenant_id -> tenants(id)`, `source_incident_id -> incidents(id)`, `target_service_id -> monitored_services(id)`, `cloned_from_scenario_id` | Tracks `CANDIDATE`/`APPROVED`/`VERIFIED`/`ARCHIVED`, `latest_version`, `verified_version`, `reuse_count`, `idx_failure_scenarios_tenant_status`, `idx_failure_scenarios_tenant_service` |
| `V11` | `failure_scenario_versions` | `id (UUID)` | `tenant_id`, `scenario_id -> failure_scenarios(id)`, `target_service_id` | `UNIQUE (scenario_id, version_number)`, immutable versioned allowlisted fault parameters, preconditions, resource limits, timeout, cleanup procedure & verification criteria |
| `V11` | `experiment_executions` | `id (UUID)` | `tenant_id`, `scenario_id`, `scenario_version_id`, `target_service_id` | Stores isolated execution status/outcome, `failure_reproduced`, `cleanup_verified`, `recovery_verified`, before/during/after metrics, deltas, criteria eval & step logs |
| `V12` | `github_connections` | `id (UUID)` | `tenant_id -> tenants(id)`, `service_id -> monitored_services(id)` | `UNIQUE (tenant_id, repo_full_name)`, AES-GCM encrypted OAuth/App token (`token_hint` only in views), granted scopes & permission verification status |
| `V12` | `github_webhook_deliveries` | `id (UUID)` | `tenant_id -> tenants(id)`, `service_id` | `UNIQUE (tenant_id, delivery_id)`, HMAC-SHA256 verification status & duplicate webhook delivery guard |
| `V12` | `deployment_policies` | `id (UUID)` | `tenant_id -> tenants(id)`, `service_id` | Configurable `warn_risk_threshold`, `block_risk_threshold`, `require_regression_execution`, `block_on_failed_experiment`, `warn_on_missing_history`, `warn_on_incomplete_github_perms`, `auto_execute_verified_scenarios` |
| `V12` | `deployment_assessments` | `id (UUID)` | `tenant_id`, `service_id`, `github_connection_id`, `policy_id` | Persists PR/Commit/Release/Webhook analysis, changed files & config findings, matched incidents, executed experiments, `experiments_actually_executed`, risk score, `PASS`/`WARNING`/`BLOCK` decision & evidence explanation |
| `V13` | `runbooks` (structured remediation) & `remediation_executions` | `id (UUID)` | `tenant_id`, `runbook_id`, `incident_id`, `service_id` | Adds `action_type`, `input_schema_json`, `requires_approval`, `timeout_seconds`, `max_retries`, `rollback_action_type`, `allow_production` on `runbooks`; persists approval trail, attempt count, `command_succeeded`, `recovery_verified`, rollback state, before/after health & step logs |

### Retention & Storage Cleanup Strategy (`TelemetryRetentionScheduler`)
* Automated hourly purge (`cron = "0 15 * * * *"`, disabled automatically when `liveops.telemetry.cleanup-enabled=false`) executes indexed bulk `DELETE` statements keyed on `ingested_at` / `received_at` / `detected_at` without loading rows into JVM memory.
* Default retention windows (`application.yml`): metrics `14d`, structured logs `7d`, alert records `30d`, anomaly detections `30d`. Batch ingestion writes in bounded chunks of `100` rows via `JdbcTemplate.batchUpdate` (`max-batch-size=250`).

---

## 3. PostgreSQL Compatibility & Future Enhancements (`V14+`)
* All `V1`–`V13` Flyway scripts use standard PostgreSQL types (`UUID`, `VARCHAR`, `TEXT`, `TIMESTAMP WITH TIME ZONE`, `DOUBLE PRECISION`, `BOOLEAN`), with zero vendor-specific native SQL queries in Spring Data JPA (`ddl-auto: validate`).
* `PostgresTestcontainersTest` verifies full `V1`–`V13` migration count (`>= 13`) and end-to-end persistence on `postgres:16-alpine` (executed automatically in GitHub Actions CI where Docker is available; skipped locally when Docker is absent).
* Future (`V14+`): Extended multi-environment canary rollout strategies.
