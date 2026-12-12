# LiveOps — Developer Handover & Codebase Mastery Guide

**Baseline Commit:** `3419841`  
**Audience:** Project owner / lead developer presenting, demonstrating, maintaining, and defending LiveOps in final-year academic evaluations and backend/SRE technical interviews.  
**Related Guides:** [ARCHITECTURE_DEEP_DIVE.md](ARCHITECTURE_DEEP_DIVE.md) · [DEMO_RUNBOOK.md](DEMO_RUNBOOK.md) · [INTERVIEW_PREPARATION.md](INTERVIEW_PREPARATION.md)

---

## 1. Executive Summary & What Makes LiveOps Different

LiveOps is **not** a generic CRUD ticket board or a chatbot wrapper. It is a **closed-loop reliability engineering platform** connecting production telemetry and failure detection directly to regression test prevention and release gating:

```text
Telemetry / Health / Alerts
  -> Anomaly Detection (ML Hybrid + Z-score fallback)
  -> Correlated Incident + Real-Time War Room (STOMP)
  -> Safe Allowlisted Remediation + Independent Recovery Verification
  -> Incident Resolution -> Versioned Regression Failure Scenario
  -> Isolated Staging Verification Run -> Verified Prevention Suite
  -> Future GitHub PR / Commit / Release -> PASS / WARNING / BLOCK Risk Decision
```

**Core Differentiator:** When an engineering team resolves an outage (for example, `ShopFlow` payment gateway timeouts exhausting DB connections during retries), LiveOps captures the failure signature into a reproducible, allowlisted scenario (`PAYMENT_TIMEOUT`), verifies cleanup and recovery in staging, and automatically re-tests that failure pattern against future releases touching payment/retry/pool configuration files. Release blocking decisions come from **explicit policy thresholds and real staging experiment outcomes**, never blindly from an LLM or ML score alone.

---

## 2. Java Backend Deep Dive (`backend/src/main/java/com/liveops/`)

LiveOps runs as a **Spring Boot 4.2.0 / Java 21 modular monolith** (`LiveopsBackendApplication`). Rather than paying cross-JVM IPC/networking overhead on a 4 GB RAM machine, all 16 vertical modules share a single ACID PostgreSQL/H2 database and JVM, while strictly scoping cross-module interactions to service boundaries and `tenant_id`.

### 2.1 Security Filters & Authentication Chain

Configured in [`SecurityConfig.java`](file:///D:/liveops/backend/src/main/java/com/liveops/config/SecurityConfig.java) (`SessionCreationPolicy.STATELESS`, `@EnableMethodSecurity`):

1. **`CorrelationIdFilter`** — Reads incoming `X-Correlation-Id` (or allocates a UUID), injects `correlationId` into SLF4J `MDC` (`logging.pattern.console`), and echoes it on responses.
2. **`RateLimitFilter`** — Sliding-window throttling backed by `RedisRateLimiter` (when `liveops.redis-enabled=true`) or `InMemoryRateLimiter` locally (`240 req/min` default). Returns HTTP `429` with `Retry-After` on burst abuse.
3. **`JwtAuthenticationFilter`** — Extracts `Authorization: Bearer <jwt>`, validates via `JwtService.parseToken()` (checking active `LIVEOPS_JWT_SECRET`, falling back read-only to `LIVEOPS_PREVIOUS_JWT_SECRET` for zero-downtime key rotation), and binds `LiveOpsPrincipal(userId, tenantId, email, fullName, role)` with `ROLE_<role>`.
4. **`ApiKeyAuthenticationFilter`** — Checks `X-LiveOps-Key` header OR Prometheus Alertmanager's native `Authorization: Bearer lo_live_...` prefix. Computes `SHA-256` via `IngestionApiKeyService.authenticateRawKey()`, binds `ApiKeyPrincipal(keyId, tenantId, applicationId, keyPrefix)` with `ROLE_INGESTION`, and rejects invalid/revoked keys immediately with `401`.

**RBAC Roles (`Role.java`):** `ORGANIZATION_OWNER` > `ADMIN` > `ENGINEER` > `VIEWER` (`VIEWER` blocked from all mutating endpoints and STOMP war-room messages).

### 2.2 Important Packages, Services, Entities & Repositories

| Package / Module | Key Classes | Core Responsibilities |
|---|---|---|
| `security` / `modules.identity` | `JwtService`, `RefreshTokenService`, `AuthService`, `StompJwtChannelInterceptor` | `BCrypt` hashing, HMAC-SHA JWT + `lo_rt_*` SHA-256 single-use refresh rotation, WebSocket auth & topic ACLs |
| `modules.organizations` | `OrganizationService`, `TeamService`, `OrganizationController`, `TeamController` | Multi-tenant orgs, team directories, last-owner demotion guard, owner/admin member governance |
| `modules.applications` | `ApplicationService`, `IngestionApiKeyService`, `ApplicationController` | App grouping, `SecureRandom` `lo_live_*` raw key returned once & hashed with SHA-256 at rest |
| `service` / `domain` (Services) | `MonitoredServiceService`, `ServiceDependencyService`, `UrlSecurityValidator` | Virtual-thread health checks, BFS blast-radius DAG, SSRF private-IP block when `allowPrivateHealthUrls=false` |
| `modules.telemetry` | `TelemetryService`, `OtelAndPrometheusService`, `TelemetryController`, `TelemetryRetentionScheduler` | Single/batch metrics (`JdbcTemplate.batchUpdate` chunks of 100), OTLP JSON & Prometheus text parsing, bulk time-based retention purge |
| `modules.anomaly` | `BaselineAnomalyService`, `AnomalyDetection`, `AnomalyDetectionRepository` | Triggers Python ML `/ml/v1/anomaly/detect` when `recent.size() >= 20` and `ML` enabled; otherwise runs deterministic Z-score (`>= 3.0`) over `>= 10` baseline points |
| `modules.alerts` | `AlertIngestionController`, `AlertIngestionService`, `AlertRecord` | Authenticated Alertmanager v4 & `/api/v1/telemetry/alerts` ingress, fingerprint normalization, `UNIQUE (tenant_id, idempotency_key)` protection, `firing -> resolved` incident auto-close |
| `service` / `web` (Incidents & Ops) | `IncidentService`, `Incident`, `SeverityCalculator`, `EscalationPolicyService`, `OutboxService`, `KafkaOutboxPublisher` | State-machine transitions, `@Version` optimistic locking, SLA timers, transactional outbox relay (`LocalOutboxPublisher` or `KafkaOutboxPublisher`) & DLQ replay |
| `modules.collaboration` | `IncidentRoomController`, `IncidentRoomService`, `IncidentSharedNotes`, `RedisStompBroadcaster` / `LocalStompBroadcaster` | `/ws` + `/ws-sockjs` STOMP war rooms (`/topic/tenants/{t}/incidents/{id}`), presence heartbeat, `@Version` optimistic-locked shared notes (`409`), `clientMessageId` dedup |
| `modules.intelligence` | `IncidentIntelligenceService`, `MlClientService`, `IncidentIntelligenceSnapshot` | Orchestrates `/ml/v1/*` HTTP calls with connect/read timeouts + circuit breaker (`3` failures -> `30s` open), persists snapshots & engineer similarity feedback |
| `modules.experiments` | `RegressionScenarioService`, `ExperimentVerificationEvaluator`, `ShopFlowIsolatedFaultAdapter` | Generates versioned allowlisted scenarios from resolved incidents, enforces `APPROVED` status + non-prod target, captures before/during/after deltas & guaranteed `finally` fault cleanup |
| `modules.deployments` | `DeploymentIntelligenceService`, `DeploymentPolicyService`, `ChangeImpactAnalyzer`, `GitHubConnectionService`, `TokenCipher` | AES-256-GCM encrypted GitHub OAuth/PATs, constant-time HMAC-SHA256 webhooks (`X-GitHub-Delivery` dedup), file/config impact analysis, staging regression runner, configurable `PASS`/`WARNING`/`BLOCK` gate |
| `modules.remediation` | `SafeRemediationService`, `AllowlistedRemediationExecutor`, `RemediationExecution` | 6 allowlisted handlers (no arbitrary shell), Owner/Admin approval gate, `409` per-service execution lock, bounded retries, before/after health check (`recoveryVerified` required for `COMPLETED`), rollback |
| `modules.analytics` | `ReliabilityAnalyticsService`, `ReliabilityAnalyticsController` | Computes 11 real metrics (frequency, MTTA, MTTR by severity, availability, recurrence, anomaly trend, FP ratio, RCA accuracy, regression coverage, experiment pass trend, deployment risk history) |
| `modules.audit` | `AuditService`, `AuditController`, `AuditLog` | Tenant-scoped immutable audit ledger readable only by `ORGANIZATION_OWNER` and `ADMIN` |

### 2.3 Real Execution Flows Inside Java Modules

#### Flow A: Incident Lifecycle State Machine (`Incident.java`) & Concurrent Locking
1. Alerts arrive at `AlertIngestionService.persistAlertIdempotently(...)`.
2. Within `requiresNewTx`, it saves `AlertRecord` (`alertRepository.saveAndFlush(record)`). Duplicate deliveries hit `uq_alert_tenant_idempotency`, catch `DataIntegrityViolationException`, and return `duplicate=true` without modifying incident counts.
3. For active alerts, `IncidentService.ingestAlertInternal(...)` synchronizes per `tenantId:fingerprint` lock key, checks active incidents (`OPEN`/`ACKNOWLEDGED`/`INVESTIGATING`) within `correlation-window-minutes` (15m), increments `alertCount`, or opens a new `Incident` with `SeverityCalculator` + SLA deadlines (`ackDueAt`, `resolveDueAt`).
4. State transitions enforce `IncidentStatus.canTransitionTo(...)`:
   - `OPEN -> ACKNOWLEDGED` (`acknowledge`)
   - `OPEN | ACKNOWLEDGED -> INVESTIGATING` (`startInvestigation`)
   - `OPEN | ACKNOWLEDGED | INVESTIGATING -> RESOLVED` (`resolve`)
   - `RESOLVED -> OPEN` (`reopen`, increments `reopenedCount`)
5. Hibernate `@Version` prevents lost concurrent updates; every state change persists an `IncidentEvent`, enqueues an `OutboxEvent`, writes an `AuditLog`, dispatches filtered `NotificationChannel` webhooks/emails, and broadcasts STOMP updates via `RealtimeBroadcaster`.

#### Flow B: Transactional Outbox Pattern (`OutboxService`)
1. Inside the same DB transaction as `Incident` changes, `OutboxService.enqueue(...)` writes `OutboxEvent(status=PENDING, payload, topic, tenantId)`.
2. Every scheduler tick (or tenant-scoped `POST /api/outbox/relay`), `OutboxService.relayPendingForTenant(tenantId)` / `relayPending()` claims up to 25 pending rows via `processOutboxBatch(...)`.
3. `OutboxPublisher` sends asynchronously to `KafkaOutboxPublisher` (Kafka topic `liveops.incidents` when `liveops.kafka-enabled=true`) or `LocalOutboxPublisher` (Spring `ApplicationEventPublisher` locally).
4. On broker exception, `attempts` increments with exponential backoff (`Math.pow(2, attempts)` seconds); after max retries, it moves to `dead_letter_events` (`FAILED`), which admins can inspect (`GET /api/outbox/dead-letters`) and replay (`POST /api/outbox/dead-letters/{id}/replay`).

---

## 3. Database Deep Dive (`V1`–`V13`)

LiveOps uses **shared-database, shared-schema multi-tenancy**: every tenant-owned table includes `tenant_id UUID NOT NULL REFERENCES tenants(id)`. All migrations reside in `backend/src/main/resources/db/migration/V1__...sql` through `V13__...sql`, compatible with both **PostgreSQL 16** (verified via CI `PostgresTestcontainersTest`) and **H2 `MODE=PostgreSQL`** locally (`spring.jpa.hibernate.ddl-auto=validate`).

### 3.1 Full Entity-Relationship Diagram

```mermaid
erDiagram
    tenants ||--o{ users : "contains"
    tenants ||--o{ teams : "organizes"
    teams ||--o{ team_members : "assigns"
    users ||--o{ team_members : "joins"
    users ||--o{ refresh_tokens : "authenticates"
    tenants ||--o{ applications : "owns"
    applications ||--o{ ingestion_api_keys : "issues SHA-256 keys"
    applications ||--o{ monitored_services : "groups"
    monitored_services ||--o{ health_check_logs : "records probes"
    monitored_services ||--o{ service_dependencies : "edges"
    monitored_services ||--o{ metric_samples : "ingests"
    monitored_services ||--o{ service_logs : "ingests"
    monitored_services ||--o{ anomaly_detections : "flags"
    monitored_services ||--o{ alert_records : "receives"
    incidents ||--o{ alert_records : "correlates"
    incidents ||--o{ incident_events : "timeline & chat"
    incidents ||--|| incident_shared_notes : "optimistic notes"
    incidents ||--|| incident_intelligence_snapshots : "ML snapshot"
    incidents ||--o{ incident_similarity_feedback : "engineer feedback"
    incidents ||--o{ failure_scenarios : "generates"
    failure_scenarios ||--o{ failure_scenario_versions : "versions"
    failure_scenarios ||--o{ experiment_executions : "runs staging"
    monitored_services ||--o{ github_connections : "AES-GCM OAuth"
    monitored_services ||--o{ deployment_assessments : "PASS/WARN/BLOCK"
    incidents ||--o{ remediation_executions : "approved fixes"
    runbooks ||--o{ remediation_executions : "executes"
    tenants ||--o{ outbox_events : "async events"
    tenants ||--o{ dead_letter_events : "DLQ"
    tenants ||--o{ audit_logs : "security trail"
```

### 3.2 Flyway Migration Summary (`V1`–`V13`)

| Migration | Tables Added / Modified | Critical Indexes & Unique Constraints |
|---|---|---|
| `V1` | `tenants`, `users`, `monitored_services`, `health_check_logs`, `incidents`, `incident_events` | `UNIQUE(tenants.slug)`, `UNIQUE(users.email)`, `UNIQUE(monitored_services.service_key)`, `idx_incidents_tenant_status`, `idx_incidents_dedup` |
| `V2` | `outbox_events`, `escalation_policies`, `notification_logs`, `service_dependencies` | `UNIQUE(source_service_id, depends_on_service_id)`, `idx_outbox_pending(status, next_retry_at)` |
| `V3` | `github_activities`, `runbooks`, `notification_channels` | `idx_github_service_time`, `idx_runbooks_tenant`, `idx_notif_channels_tenant` |
| `V4` | `teams`, `team_members`, `applications`, `ingestion_api_keys`, `audit_logs` | `UNIQUE(tenant_id, name)` teams, `UNIQUE(team_id, user_id)`, `UNIQUE(tenant_id, slug)` apps, `UNIQUE(key_prefix)` + `idx_apikey_hash` |
| `V5` | `refresh_tokens`, updates `users.role` (`RESPONDER` -> `ENGINEER`) | `UNIQUE(token_hash)`, `idx_refresh_user(user_id, revoked_at)` |
| `V6` | `metric_samples`, `service_logs`, `alert_records`, `anomaly_detections` | `UNIQUE(tenant_id, idempotency_key)` on `alert_records`, `CHECK` on log levels & alert statuses, indexed on `(tenant_id, service_id, *_at DESC)` & retention timestamps |
| `V7` | Altered `monitored_services` | Adds `tier`, `runtime`, `version_tag`, `prometheus_scrape_url`, `metadata_json` |
| `V8` | Altered `incidents` & `alert_records`, added `dead_letter_events` | Adds `version` (`@Version`), `group_key`, `investigating_at`, `reopened_count`, `idx_incidents_tenant_group_status`, `idx_dlq_tenant_time` |
| `V9` | `incident_intelligence_snapshots`, `incident_similarity_feedback` | `UNIQUE(tenant_id, incident_id)` snapshots, `UNIQUE(tenant_id, incident_id, similar_incident_id)` feedback |
| `V10` | Altered `incident_events`, added `incident_shared_notes` | `UNIQUE(tenant_id, incident_id, client_message_id)` chat/note dedup; `UNIQUE(tenant_id, incident_id)` + `@Version` shared notes |
| `V11` | `failure_scenarios`, `failure_scenario_versions`, `experiment_executions` | `UNIQUE(scenario_id, version_number)`, stores preconditions, fault params, before/during/after snapshots, cleanup/recovery verification flags |
| `V12` | `github_connections`, `github_webhook_deliveries`, `deployment_policies`, `deployment_assessments` | `UNIQUE(tenant_id, repo_full_name)`, `UNIQUE(tenant_id, delivery_id)` webhook dedup |
| `V13` | Altered `runbooks`, added `remediation_executions` | Structured runbook action schemas, approval user/comment timestamps, `command_succeeded`, `recovery_verified`, rollback state |

### 3.3 Transaction Boundaries & Retention
- **HTTP Requests:** Controllers delegate to transactional services (`@Transactional` or `TransactionTemplate` with `PROPAGATION_REQUIRES_NEW` inside `AlertIngestionService` so duplicate `DataIntegrityViolationException` catches never roll back the caller's batch loop).
- **Async Executions (`RegressionScenarioService` & `SafeRemediationService`):** Lock acquiring (`activeServiceExecutions.putIfAbsent` -> `409`), progress writes (`persistProgress`), and guaranteed cleanup/final persistence run in distinct short `TransactionTemplate` transactions so database connections are never held open during HTTP probes/sleeps (`open-in-view=false`).
- **Retention (`TelemetryRetentionScheduler`):** Hourly `@Scheduled` bulk deletes purge rows older than `14d` metrics / `7d` logs / `30d` alerts & anomalies without loading rows into heap memory.

---

## 4. Seven Core End-to-End Code Workflows

### Workflow 1: Telemetry Ingestion -> Anomaly Detection
1. **ShopFlow / External Agent** posts to `POST /api/v1/telemetry/metrics/batch` (or `/api/v1/telemetry/otel/metrics`, `/api/v1/telemetry/prometheus/{id}`) with header `X-LiveOps-Key: lo_live_...`.
2. **`ApiKeyAuthenticationFilter`** hashes key (`SHA-256`) -> loads `ApiKeyPrincipal`.
3. **`TelemetryController`** passes to **`TelemetryService.ingestMetricBatch`**, validating finite values, unit allowlist, timestamp bounds, and matching `tenantId` & `applicationId` (`403` on mismatch).
4. Rows persist into `metric_samples` (`JdbcTemplate.batchUpdate` chunks of 100).
5. **`BaselineAnomalyService.evaluateMetric`** fetches top 50 samples for `(tenantId, serviceId, metricName)`:
   - `< 10`: returns empty (prevents cold-start noise).
   - `>= 20` & `liveops.ml.enabled=true`: calls FastAPI `POST /ml/v1/anomaly/detect` (`MlClientService`, with circuit breaker) -> stores `HYBRID_ISO_OCSVM_ML` row in `anomaly_detections`.
   - Else / on ML failure: computes Java Z-score (`>= 3.0`) -> stores `BASELINE_ZSCORE_FALLBACK` (`fallbackUsed=true`).
6. Frontend **`TelemetryPanel.tsx`** queries `GET /api/v1/telemetry/metrics` & `GET /api/v1/telemetry/anomalies` and plots interactive SVG charts via **`MetricChart.tsx`**.

### Workflow 2: Alert Ingestion -> Automatic Incident Creation
1. **Alertmanager / ShopFlow Shipper** sends `Alertmanager v4` JSON to `POST /api/v1/webhooks/alertmanager/{serviceKey}` with `X-LiveOps-Key` or `Authorization: Bearer lo_live_...`.
2. **`AlertIngestionController`** authorizes `@PreAuthorize("hasRole('INGESTION')")` and delegates to **`AlertIngestionService.ingestAlertmanagerWebhook`**.
3. Validates schema, resolves `MonitoredService` by `serviceKey` (and optional `labels.service_key` within the same org+app), computes deterministic SHA-256 `idempotencyKey`.
4. Persists `AlertRecord` into `alert_records` (`uq_alert_tenant_idempotency` suppresses retries idempotently).
5. `FIRING` calls **`IncidentService.ingestAlertInternal`** -> correlates active incident by fingerprint/groupKey or inserts a new `Incident` (`incidents` + `incident_events` + `outbox_events`), calculates SLA deadlines, dispatches channels, and broadcasts STOMP `INCIDENT_CREATED`.
6. When Alertmanager later sends `status: "resolved"`, AlertIngestionService resolves open/acknowledged matching incident (`RESOLVED` event + timeline). Frontend **`AlertsPanel.tsx`** & **`IncidentsPanel.tsx`** update via REST/STOMP.

### Workflow 3: Incident Acknowledgement & Investigation
1. Engineer clicks **Acknowledge** / **Investigate** / **Assign** / **Resolve** in **`IncidentsPanel.tsx`**.
2. Calls `POST /api/incidents/{id}/acknowledge` (etc.) with Bearer JWT -> **`IncidentController`** (`@PreAuthorize("hasAnyRole('ORGANIZATION_OWNER','ADMIN','ENGINEER')")`).
3. **`IncidentService`** loads `Incident` scoped by `tenantId`, verifies assignee `User` belongs to `tenantId`, executes `Incident.acknowledge(now)` (validated state machine), appends `IncidentEvent`, enqueues `OutboxEvent`, logs `AuditLog`, and broadcasts over STOMP `/topic/tenants/{t}/incidents`.

### Workflow 4: Real-Time Incident Collaboration (Live Room)
1. **`App.tsx`** & [`ws.ts`](file:///D:/liveops/frontend/src/ws.ts) establish STOMP over `/ws` with `Authorization: Bearer <jwt>` (`StompJwtChannelInterceptor` validates JWT on `CONNECT`, enforces `/topic/tenants/{t}/...` ownership on `SUBSCRIBE` & `SEND`, and blocks `VIEWER` sends).
2. Opening **Live Incident Room** calls `POST /api/v1/incidents/{id}/room/join` & subscribes to `/topic/tenants/{t}/incidents/{id}` and `/room`.
3. Responder presence heartbeats update `IncidentRoomPresenceStore` (`RedisIncidentRoomPresenceStore` or `InMemoryIncidentRoomPresenceStore`).
4. Sending chat attaches a client-generated `clientMessageId`; `IncidentService.postChatMessage` enforces `UNIQUE (tenant_id, incident_id, client_message_id)` in `incident_events`.
5. Saving shared notes checks `@Version` (`expectedVersion`) in `incident_shared_notes`, returning `409 Conflict` on stale concurrent edits so engineers never silently overwrite each other's notes. Reconnects catch up seamlessly via `GET /api/v1/incidents/{id}/room?after=<lastSeenTs>`.

### Workflow 5: Approved Remediation & Recovery Verification
1. Engineer selects an allowlisted action (e.g., `RESTART_DEMO_SERVICE`) in **`RemediationPanel.tsx`** -> `POST /api/v1/remediation/executions`.
2. **`SafeRemediationService.requestRemediation`** validates service/incident ownership, checks non-prod target via `UrlSecurityValidator` (`resolveSafeTargetBaseUrl`), and persists `RemediationExecution` in `PENDING_APPROVAL` status (`remediation_executions`).
3. Owner/Admin clicks **Approve & Execute** -> `POST /api/v1/remediation/executions/{id}/approve` (`@PreAuthorize("hasAnyRole('ORGANIZATION_OWNER','ADMIN')")`).
4. `approve` re-checks `PENDING_APPROVAL` inside transaction, transitions to `APPROVED`, acquires per-service lock (`activeServiceRemediations.putIfAbsent` -> `409` on concurrent run), marks `RUNNING`, and submits async execution.
5. `runRemediationAsync`: probes `beforeHealth` -> invokes **`AllowlistedRemediationExecutor`** (ShopFlow HTTP handler with bounded retries) -> independently probes `afterHealth`.
6. Marks `COMPLETED` **only if** `afterHealth.healthy() && errorRatePct <= 5.0 && faultsCleared`; otherwise persists `FAILED` (or `TIMED_OUT`/`CANCELLED`). Writes timeline note, notification, and audit entry.

### Workflow 6: Incident-to-Regression Scenario Generation & Execution
1. After resolving an incident, Engineer clicks **Generate Regression Scenario** in **`IncidentsPanel.tsx`** (`POST /api/v1/regression/incidents/{id}/generate`).
2. **`RegressionScenarioService`** + `IncidentToScenarioGenerator` extracts failure signature, selects allowlisted `ExperimentFailureType` (`PAYMENT_TIMEOUT`, `QUEUE_BACKLOG`, `DB_POOL_STRESS`, `HTTP_FAILURE`, `SERVICE_LATENCY`), preconditions, bounds, and cleanup procedure into `failure_scenarios` + `failure_scenario_versions` (`status=CANDIDATE`, `v1`).
3. Engineer reviews/edits (`PUT /scenarios/{id}` -> `v2`) and approves (`POST /scenarios/{id}/approve` -> `APPROVED`) in **`RegressionPanel.tsx`**.
4. Engineer clicks **Execute Isolated Experiment** (`POST /scenarios/{id}/execute` -> `202 Accepted` + `experiment_executions`).
5. Async runner probes baseline (`PRECONDITION`), injects allowlisted fault via **`ShopFlowIsolatedFaultAdapter`**, runs bounded probes (`during`), **always resets faults in `finally`** (`CLEANUP`), probes recovery (`after`), and runs **`ExperimentVerificationEvaluator`**. Only when fault reproduction AND cleanup AND recovery pass does scenario status promote to `VERIFIED` (`PASSED`); otherwise persists `FAILED_NOT_REPRODUCED`, `FAILED_RECOVERY_UNVERIFIED`, `PRECONDITION_FAILED`, or `TIMED_OUT`.

### Workflow 7: GitHub Webhook -> Failure-Aware Deployment Risk Assessment
1. GitHub sends signed `pull_request` / `push` / `release` webhook to `POST /api/v1/webhooks/github/{serviceKey}` (or Engineer clicks **Analyze PR / Release** in **`DeploymentsPanel.tsx`** -> `POST /api/v1/deployments/evaluate`).
2. **`DeploymentIntelligenceService`** verifies `X-Hub-Signature-256` (`403` on missing secret or invalid HMAC) and `UNIQUE (tenant_id, delivery_id)` (`X-GitHub-Delivery`).
3. Decrypts stored GitHub token via **`TokenCipher`** (AES-256-GCM) if connected, fetches PR/commit changed files (`GitHubApiClient`), and inspects `retry`, `pool`, `timeout`, `db`, `migration` config sensitivity via **`ChangeImpactAnalyzer`**.
4. Matches tenant historical incidents (`matchHistoricalIncidents`), selects relevant `APPROVED`/`VERIFIED` `FailureScenario` records (`selectRelevantScenarios`), and automatically runs safe staging experiments via `RegressionScenarioService` against isolated non-production URLs.
5. **`calculatePolicyDecision`** blends deterministic score (config risk + matched outages + anomalies + experiment outcomes + permission completeness) with bounded ML risk (`0.82 * detScore + 0.18 * mlScore`), enforces **`DeploymentPolicy`** rules (`warnRiskThreshold`, `blockRiskThreshold`, `requireRegressionExecution`, `blockOnFailedExperiment`, invariant that failed experiments never get `PASS`), saves `deployment_assessments`, and renders full evidence breakdown in **`DeploymentsPanel.tsx`**.

---

## 5. Honest System Boundaries (Implemented vs. Conditional / Unverified)

| Capability | Actual Status at `3419841` | Exact Notes |
|---|---|---|
| Core Auth, Multi-Tenancy, RBAC, Apps/Keys, Audit Trail | **Fully Implemented & Verified** | Tested locally + Chrome E2E + CI |
| Telemetry (Metrics/Logs/OTLP/Prom) + Anomaly Engine | **Fully Implemented & Verified** | ShopFlow + ML `ml-v1.1.0` + Z-score fallback |
| Alertmanager v4 / Legacy Webhook Auth + Correlation | **Fully Implemented & Verified** | Both webhooks require credentials (`401`/`403` enforced) |
| Live STOMP Incident Room + Shared Notes (`409`) | **Implemented & Single-Node Verified** | Cross-pod `RedisStompBroadcaster` implemented behind `liveops.redis-enabled=true`; multi-pod runtime not benchmarked |
| Safe Remediation & Regression Experiments | **Implemented & Verified** | Verified end-to-end against HTTP handlers / ShopFlow |
| Failure-Aware Deployment Gate + Signed Webhooks | **Implemented & Verified** | Tested against HTTP OAuth/API mocks + ShopFlow staging |
| PostgreSQL 16 + Flyway `V1`–`V13` | **Verified on CI / Not Locally** | Passed via `PostgresTestcontainersTest` on GitHub Actions CI `Run 48976052330`; local Windows lacks Docker |
| Docker Compose Multi-Container Stack | **Validated on CI / Not Locally** | CI validated Compose & Docker image builds; local Windows runs Lightweight H2 Mode |
| External GitHub.com OAuth / Live Slack / SMTP | **Partial / Env-Dependent** | Real HTTP/encryption implemented; live external provider credentials not exercised locally |
