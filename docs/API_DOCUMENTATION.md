# LiveOps — API Documentation

## 1. REST Conventions
* **Base Paths:** Existing endpoints remain active at `/api/...`; new Phase 2+ contracts are versioned under `/api/v1/...` (with OpenAPI/Swagger UI at `/swagger-ui.html`).
* **Authentication:**
  * User endpoints: `Authorization: Bearer <JWT>` (extracts `LiveOpsPrincipal(userId, tenantId, email, fullName, role)`).
  * Telemetry/Alert ingestion & Alertmanager webhooks: `X-LiveOps-Key: <apiKey>` (or Alertmanager `Authorization: Bearer <apiKey>`) scoped to the owning organization/application (`401` on missing/invalid key, `403` on cross-tenant/cross-app key). GitHub webhooks require configured `X-Hub-Signature-256` (`HMAC-SHA256`) for external deliveries or an authenticated non-`VIEWER` organization JWT.
* **Error Format:** JSON payload `{ "timestamp", "status", "error", "message", "correlationId" }`.
* **Correlation:** `X-Correlation-Id` accepted on ingress or generated per request and propagated in logs + responses.

---

## 2. Currently Implemented Endpoints

| Group | Method & Path | Auth / Role | Purpose |
|---|---|---|---|
| Auth (v1 & legacy) | `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout` | Public (rate-limited) | Register org+`ORGANIZATION_OWNER`, login, rotate refresh token, revoke refresh token (also mapped at `/api/auth/*`) |
| Auth (v1 & legacy) | `GET /api/v1/auth/me`, `GET /api/v1/auth/members`, `POST /api/v1/auth/members` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN` | Current user profile, member directory, invite/create user |
| Organizations (v1) | `GET/PATCH /api/v1/organizations/current` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN` | Read or rename authenticated organization (`principal.tenantId()`) |
| Org Members (v1) | `GET/POST /api/v1/organizations/current/members`, `PATCH .../members/{userId}/role`, `DELETE .../members/{userId}` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN` | Invite members, update roles (with last-owner guard & owner-only privileged changes), remove members |
| Services | `GET /api/services?applicationId=`, `GET /api/services/{id}`, `GET /api/services/{id}/checks` | Authenticated | List (app-filtered), service metadata/details, probe history |
| Services | `POST /api/services`, `PATCH /api/services/{id}`, `PATCH /api/services/{id}/toggle`, `POST /api/services/{id}/probe`, `POST /api/services/{id}/scrape-prometheus` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Register, update config/metadata, toggle, manual probe, Prometheus `/metrics` scrape (also `/api/v1/services`) |
| Dependencies | `GET /api/services/dependencies`, `GET /api/services/{id}/blast-radius` | Authenticated | Topology & BFS blast radius |
| Dependencies | `POST /api/services/dependencies`, `DELETE /api/services/dependencies/{id}` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Manage DAG edges |
| Incidents | `GET /api/incidents?status=&severity=&serviceId=&search=`, `GET /api/incidents/{id}`, `GET /{id}/events?after=`, `GET /{id}/alerts`, `GET /{id}/notifications` | Authenticated | Filterable list, inspect, delta/full audit timeline, correlated alerts & notifications (also `/api/v1/incidents`) |
| Incidents | `POST /api/incidents`, `/{id}/acknowledge`, `/{id}/investigate`, `/{id}/assign`, `/{id}/resolve`, `/{id}/reopen`, `/{id}/notes`, `/{id}/chat` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Validated state-machine lifecycle transitions, assignment & idempotent `clientMessageId` notes/chat |
| Incident Room (v1) | `GET /api/v1/incidents/{id}/room?after=`, `POST .../room/{join,leave,heartbeat}`, `PUT .../room/shared-notes` | Authenticated / Mutate for notes (`409` on version conflict) | Room state/reconnect delta sync, participant presence & optimistic-locked shared notes (also mapped at `/api/...` & STOMP `/app/incidents/{id}/*` — see [WEBSOCKET_PROTOCOL.md](WEBSOCKET_PROTOCOL.md)) |
| Alerts Query (v1) | `GET /api/v1/alerts?serviceId=&status=&severity=&limit=`, `GET /api/v1/alerts/{alertId}` | Authenticated (`tenant_id` isolated) | Filterable alert list & detailed metadata/labels/incident links |
| Webhooks | `POST /api/webhooks/alerts/{serviceKey}` | `X-LiveOps-Key` or Organization JWT (`ENGINEER+`) | Authenticated alert ingestion + dedup (`401`/`403` if missing/cross-tenant) |
| GitHub | `POST /api/webhooks/github/{serviceKey}` | `X-Hub-Signature-256` HMAC (required if external) or Org JWT (`ENGINEER+`) | Push & PR ingestion |
| GitHub | `GET /api/github/activities`, `GET /api/services/{id}/github` | Authenticated | Recent repo activity |
| Runbooks | `GET /api/runbooks`, `POST /api/runbooks`, `DELETE /api/runbooks/{id}`, `POST /api/runbooks/{id}/execute` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Runbook management & run |
| Operations | `GET /api/analytics`, `GET /api/outbox`, `POST /api/outbox/relay`, `GET /api/outbox/dead-letters`, `POST /api/outbox/dead-letters/{id}/replay`, `GET /api/notifications`, `POST /api/presence/heartbeat`, `GET /api/presence` | Authenticated / `ADMIN` for relay & replay | Metrics, outbox, DLQ replay, presence |
| Policies/Alerts | `POST /api/escalation-policies`, `POST /api/notification-channels` (+ `GET`, `PATCH toggle`) | `ORGANIZATION_OWNER`, `ADMIN` | Escalation & notification rules |
| Observability | `GET /actuator/health`, `GET /actuator/prometheus`, `GET /v3/api-docs`, `GET /swagger-ui.html` | Public | Health, Prometheus, OpenAPI |
| Teams (v1) | `GET/POST /api/v1/teams`, `GET/POST /api/v1/teams/{id}/members`, `DELETE /api/v1/teams/{id}/members/{userId}` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN` | Team & membership management |
| Apps & Keys (v1) | `GET/POST /api/v1/applications`, `GET /api/v1/applications/{id}` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Application registration |
| API Keys (v1) | `GET/POST /api/v1/applications/{id}/api-keys`, `POST .../rotate`, `DELETE .../{keyId}` | Authenticated / `ORGANIZATION_OWNER`, `ADMIN` | SHA-256 key issue, rotate, revoke |
| Ingestion Auth | `GET /api/v1/ingestion/whoami` | `X-LiveOps-Key` (`ROLE_INGESTION`) | Verify application API key |
| Audit Logs (v1) | `GET /api/v1/audit-logs?action=&page=0&size=50` | `ORGANIZATION_OWNER`, `ADMIN` | Paginated tenant audit trail |
| Telemetry Metrics (v1) | `POST /api/v1/telemetry/metrics`, `POST /api/v1/telemetry/metrics/batch` | `X-LiveOps-Key` (`ROLE_INGESTION`, rate-limited) | Single & chunked batch metric ingestion (`202` / `207` partial errors) |
| Telemetry OTLP (v1) | `POST /api/v1/telemetry/otel/metrics`, `POST /api/v1/telemetry/otel/logs` | `X-LiveOps-Key` (`ROLE_INGESTION`, rate-limited) | OpenTelemetry OTLP-JSON metrics and structured log records ingestion |
| Telemetry Prom (v1) | `POST /api/v1/telemetry/prometheus/{serviceId}` | `X-LiveOps-Key` (`ROLE_INGESTION`, `text/plain`) | Prometheus 0.0.4 exposition text parser & batch ingestion |
| Telemetry Logs (v1) | `POST /api/v1/telemetry/logs`, `POST /api/v1/telemetry/logs/batch` | `X-LiveOps-Key` (`ROLE_INGESTION`, rate-limited) | Single & chunked batch structured log ingestion (`202` / `207` partial errors) |
| Telemetry Alerts (v1) | `POST /api/v1/telemetry/alerts` | `X-LiveOps-Key` + optional `Idempotency-Key` | Authenticated idempotent alert ingestion -> incident lifecycle |
| Alertmanager v4 (v1) | `POST /api/v1/webhooks/alertmanager/{serviceKey}` | `X-LiveOps-Key` or `Authorization: Bearer lo_live_...` (`ROLE_INGESTION`) | Key-authenticated, idempotent Alertmanager v4 webhook (`firing`/`resolved`, deduplicates retries) |
| Alertmanager API (v1) | `POST /api/v1/webhooks/alertmanager` | `X-LiveOps-Key` (`ROLE_INGESTION`) | Key-authenticated Alertmanager v4 ingestion mapped via `labels.service_key`/`service` |
| Telemetry Query (v1) | `GET /api/v1/telemetry/metrics`, `GET /api/v1/telemetry/metrics/names`, `GET /api/v1/telemetry/logs`, `GET /api/v1/telemetry/alerts`, `GET /api/v1/telemetry/anomalies` | Authenticated (`tenant_id` isolated) | Time-range metric/log retrieval, metric discovery, alert history, and ML/fallback anomalies |
| Intelligence (v1) | `GET /api/v1/incidents/{id}/intelligence`, `GET /api/v1/intelligence/models`, `GET /api/v1/intelligence/history` | Authenticated (`tenant_id` isolated) | Retrieve/compute persisted ML/fallback intelligence snapshot, model metadata & history (also mapped at `/api/...`) |
| Intelligence (v1) | `POST /api/v1/incidents/{id}/intelligence/refresh`, `POST .../feedback`, `POST /api/v1/intelligence/release-risk` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Recompute snapshot, submit similarity feedback, evaluate release risk (`ALLOW`/`WARN`/`BLOCK`, also `/api/v1/deployments/risk-score`) |
| Regression Prevention (v1) | `GET /api/v1/regression/summary`, `GET /api/v1/regression/scenarios`, `GET .../scenarios/{id}`, `GET /api/v1/regression/executions`, `GET .../executions/{id}` | Authenticated (`tenant_id` isolated) | Suite summary, filterable scenario library / verified suite (`verifiedOnly=true`), immutable version history, live execution status & before/after evidence |
| Regression Prevention (v1) | `POST /api/v1/regression/incidents/{id}/generate`, `POST /scenarios`, `PUT /scenarios/{id}`, `POST /scenarios/{id}/{approve,archive,clone,execute}`, `POST /executions/{id}/cancel` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Generate from resolved incident, versioned edits, review/approval, scenario cloning, isolated allowlisted fault execution (`202`), timeout/cancel & guaranteed cleanup |
| GitHub Release Gate (v1) | `GET /api/v1/github/oauth/config`, `GET /connections`, `GET /deliveries`, `POST /api/v1/webhooks/github/{serviceKey}` | Authenticated / HMAC-SHA256 webhook | OAuth setup, encrypted repo connections, permission verification, idempotent (`X-GitHub-Delivery`) PR/commit/release/deployment webhooks -> automated risk assessment |
| GitHub Release Gate (v1) | `POST /api/v1/github/oauth/exchange`, `POST /connections`, `POST /connections/{id}/verify` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | OAuth code exchange, repository registration, live GitHub scope/permission check |
| Deployment Intelligence (v1) | `GET /api/v1/deployments/summary`, `GET /api/v1/deployments`, `GET /api/v1/deployments/{id}`, `GET /api/v1/deployments/policies` | Authenticated (`tenant_id` isolated) | Deployment risk history, evidence reports (changed configs, matched incidents, executed experiments, policy decision) & active policies |
| Deployment Intelligence (v1) | `POST /api/v1/deployments/evaluate` (`ENGINEER+`), `POST /api/v1/deployments/policies` (`ADMIN+`) | `ENGINEER+` / `ADMIN+` | Trigger PR/release evaluation (with staging regression execution) and configure blocking/warning thresholds |
| Safe Remediation (v1) | `GET /api/v1/remediation/actions`, `GET /api/v1/remediation/stats`, `GET /api/v1/remediation/executions`, `GET .../executions/{id}` | Authenticated (`tenant_id` isolated) | Allowlisted action catalog & schemas, per-action recovery success statistics, execution audit trail & before/after health |
| Safe Remediation (v1) | `PUT /api/v1/remediation/runbooks/{id}/config`, `POST /api/v1/remediation/executions`, `POST .../executions/{id}/{execute,cancel,rollback}` | `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER` | Configure structured runbooks, request allowlisted remediation, execute approved runs, cancel & trigger safe rollback |
| Safe Remediation (v1) | `POST /api/v1/remediation/executions/{id}/approve`, `POST /api/v1/remediation/executions/{id}/reject` | `ORGANIZATION_OWNER`, `ADMIN` | Explicit approval/rejection gate for risky remediation actions |
| Reliability Analytics (v1) | `GET /api/v1/analytics/reliability?organizationId=&from=&to=&applicationId=&serviceId=&severity=` | Authenticated (`tenant_id` isolated, `403` on cross-org filter) | Aggregated reliability analytics (incident frequency, MTTA/MTTR by severity, service availability, recurring patterns, anomaly frequency, false-positive ratios, RCA performance, regression coverage, experiment pass trend, deployment risk history) |

---

## 3. Python ML Service Internal Contracts (`ml-service/` — Port `8090` / `18090`)
Protected by optional shared header `X-LiveOps-ML-Secret`; accepts tenant-scoped payloads built exclusively by Java Spring Boot (zero direct DB access from Python). Training (`POST /ml/v1/models/train`) fails closed unless `X-LiveOps-Admin-Key` / `X-LiveOps-ML-Secret` matches configured server secret:
* `GET /health`, `GET /ml/v1/models/metadata`, `GET /ml/v1/models/evaluation`
* `POST /ml/v1/models/train` (protected admin training pipeline)
* `POST /ml/v1/anomaly/detect`, `POST /ml/v1/fingerprint`, `POST /ml/v1/incidents/similar`, `POST /ml/v1/incidents/root-cause`, `POST /ml/v1/incidents/recurrence-risk`, `POST /ml/v1/remediation/rank`, `POST /ml/v1/deployments/risk-score`

---

## 4. Legacy Webhook Caller Migration Guide
Unauthenticated webhook requests to `POST /api/webhooks/alerts/{serviceKey}` and `POST /api/v1/webhooks/alertmanager/{serviceKey}` are now **rejected (`401 Unauthorized`)**:
1. **Alertmanager (`POST /api/v1/webhooks/alertmanager/{serviceKey}`):** Issue an Application Ingestion API Key (`lo_live_...`) via `POST /api/v1/applications/{appId}/api-keys`, then pass it via `X-LiveOps-Key: <rawKey>` or configure Prometheus Alertmanager's native HTTP Bearer authorization (`http_config: { authorization: { type: Bearer, credentials: '<rawKey>' } }`).
2. **Alert Webhooks (`POST /api/webhooks/alerts/{serviceKey}`):** Send either `X-LiveOps-Key: <rawKey>` (matching the service's application/organization) or a tenant user `Authorization: Bearer <JWT>` (`ORGANIZATION_OWNER`, `ADMIN`, or `ENGINEER`). Cross-tenant callers and `VIEWER` accounts are rejected with `403 Forbidden`.
3. **GitHub Webhooks (`POST /api/webhooks/github/{serviceKey}` & `POST /api/v1/webhooks/github/{serviceKey}`):** Configure a non-blank webhook secret on the monitored service / GitHub connection so external GitHub deliveries include valid `X-Hub-Signature-256`; unconfigured external calls return `403 Forbidden`.

---

## 5. Next Planned Endpoints
* Multi-stage canary promotion webhooks & automated rollback rules
