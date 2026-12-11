# LiveOps — API Documentation

## 1. REST Conventions
* **Base Paths:** Existing endpoints remain active at `/api/...`; new Phase 2+ contracts are versioned under `/api/v1/...` (with OpenAPI/Swagger UI at `/swagger-ui.html`).
* **Authentication:**
  * User endpoints: `Authorization: Bearer <JWT>` (extracts `LiveOpsPrincipal(userId, tenantId, email, fullName, role)`).
  * Telemetry/Alert ingestion endpoints: `X-LiveOps-Key: <apiKey>` (or public service webhook key `serviceKey` / HMAC-SHA256 for GitHub).
* **Error Format:** JSON payload `{ "timestamp", "status", "error", "message", "correlationId" }`.
* **Correlation:** `X-Correlation-Id` accepted on ingress or generated per request and propagated in logs + responses.

---

## 2. Currently Implemented Endpoints

| Group | Method & Path | Auth / Role | Purpose |
|---|---|---|---|
| Auth | `POST /api/auth/register`, `POST /api/auth/login` | Public | Register org+admin / login |
| Auth | `GET /api/auth/me`, `GET /api/auth/members` | Authenticated | Current user & org members |
| Auth | `POST /api/auth/members` | `ADMIN` | Create org user |
| Services | `GET /api/services`, `GET /api/services/{id}/checks` | Authenticated | List services & probe history |
| Services | `POST /api/services`, `PATCH /api/services/{id}/toggle`, `POST /api/services/{id}/probe` | `ADMIN`, `RESPONDER` | Register, toggle, manual probe |
| Dependencies | `GET /api/services/dependencies`, `GET /api/services/{id}/blast-radius` | Authenticated | Topology & BFS blast radius |
| Dependencies | `POST /api/services/dependencies`, `DELETE /api/services/dependencies/{id}` | `ADMIN`, `RESPONDER` | Manage DAG edges |
| Incidents | `GET /api/incidents`, `GET /api/incidents/{id}`, `GET /api/incidents/{id}/events` | Authenticated | List, inspect, timeline |
| Incidents | `POST /api/incidents`, `/{id}/acknowledge`, `/{id}/assign`, `/{id}/resolve`, `/{id}/chat` | `ADMIN`, `RESPONDER` | Lifecycle & war-room chat |
| Webhooks | `POST /api/webhooks/alerts/{serviceKey}` | `serviceKey` | Alert ingestion + dedup |
| GitHub | `POST /api/webhooks/github/{serviceKey}` | HMAC-SHA256 | Push & PR ingestion |
| GitHub | `GET /api/github/activities`, `GET /api/services/{id}/github` | Authenticated | Recent repo activity |
| Runbooks | `GET /api/runbooks`, `POST /api/runbooks`, `DELETE /api/runbooks/{id}`, `POST /api/runbooks/{id}/execute` | `ADMIN`, `RESPONDER` | Runbook management & run |
| Operations | `GET /api/analytics`, `GET /api/outbox`, `GET /api/notifications`, `POST /api/presence/heartbeat`, `GET /api/presence` | Authenticated | Metrics, outbox, presence |
| Policies/Alerts | `POST /api/escalation-policies`, `POST /api/notification-channels` (+ `GET`, `PATCH toggle`) | `ADMIN` | Escalation & notification rules |
| Observability | `GET /actuator/health`, `GET /actuator/prometheus`, `GET /v3/api-docs`, `GET /swagger-ui.html` | Public | Health, Prometheus, OpenAPI |
| Teams (v1) | `GET/POST /api/v1/teams`, `GET/POST /api/v1/teams/{id}/members`, `DELETE /api/v1/teams/{id}/members/{userId}` | Authenticated / `ADMIN` | Team & membership management |
| Apps & Keys (v1) | `GET/POST /api/v1/applications`, `GET /api/v1/applications/{id}` | Authenticated / `ADMIN`, `RESPONDER` | Application registration |
| API Keys (v1) | `GET/POST /api/v1/applications/{id}/api-keys`, `POST .../rotate`, `DELETE .../{keyId}` | Authenticated / `ADMIN` | SHA-256 key issue, rotate, revoke |
| Ingestion Auth | `GET /api/v1/ingestion/whoami` | `X-LiveOps-Key` (`ROLE_INGESTION`) | Verify application API key |
| Audit Logs (v1) | `GET /api/v1/audit-logs?action=&page=0&size=50` | `ADMIN` | Paginated tenant audit trail |

---

## 3. Planned Phase 3–5 Endpoints (`/api/v1/...`)
* **Telemetry & Alertmanager:** `POST /api/v1/telemetry/metrics`, `POST /api/v1/telemetry/logs`, `GET /api/v1/services/{id}/metrics`, `POST /api/v1/webhooks/alertmanager/{serviceKey}`
* **Anomaly & Intelligence:** `GET /api/v1/services/{id}/anomalies`, `GET /api/v1/incidents/{id}/intelligence`, `POST /api/v1/incidents/{id}/intelligence/feedback`
* **Remediation Workflow:** `POST /api/v1/incidents/{id}/remediations`, `POST /api/v1/remediations/{id}/approve`, `POST /api/v1/remediations/{id}/execute`
* **Incident-to-Prevention:** `POST /api/v1/incidents/{id}/scenarios/generate`, `GET/PUT /api/v1/scenarios`, `POST /api/v1/scenarios/{id}/approve`, `POST /api/v1/scenarios/{id}/run`, `GET /api/v1/experiments`
* **Deployments & Audit:** `POST /api/v1/deployments/evaluate`, `GET /api/v1/deployments`, `GET/POST /api/v1/deployment-policies`, `GET /api/v1/audit-logs`
