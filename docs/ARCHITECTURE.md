# LiveOps — System Architecture

**LiveOps** is an AI-assisted, closed-loop incident response and failure-aware deployment intelligence platform.

---

## 1. Environment-Driven Runtime Strategy

Inspected target machine specs:
- **OS:** Windows 10 Pro, **RAM:** `3.91 GB` total (`~0.59 GB` free), **Disk:** `C:` `2.32 GB` free, `D:` `94.72 GB` free.
- **Runtimes:** Java `21.0.11 LTS`, Node `v22.23.1`, npm `10.9.8`, Python `3.12.0`, Git `2.54.0`.
- **Docker:** Not installed locally.

Because Docker Desktop + WSL2 + Kafka + Postgres + Redis exceeds available local RAM/C: disk, LiveOps supports **two identical behavioral modes**:
1. **Lightweight Local Mode (Default on this machine):** Spring Boot (`-Xmx512m`) with H2 (`MODE=PostgreSQL`) + Flyway migrations, in-process `LocalOutboxPublisher`, `InMemoryPresenceService`, local Python FastAPI `ml-service` (`:8090`), local Python FastAPI `shopflow` (`:8095`), and Vite React (`:5173`).
2. **Containerized / Production Mode (`docker-compose.yml` / AWS):** PostgreSQL 16, Redis 7, Apache Kafka 3.8, Prometheus, Grafana, Backend, Frontend, ML Service, and ShopFlow.

---

## 2. High-Level System Architecture

```mermaid
flowchart LR
    UI["React + TypeScript Console (:5173)"]
    SF["ShopFlow Simulator (FastAPI :8095)"]
    GH["GitHub / Alertmanager Webhooks"]

    subgraph BE["LiveOps Spring Boot Modular Monolith (:8080)"]
        SEC["JWT / API Key / Rate Limit / RBAC"]
        CORE["16 Domain Modules"]
        OB["Transactional Outbox"]
        WS["STOMP Broker / Redis PubSub"]
    end

    DB[("PostgreSQL 16 / H2 PG-Mode")]
    KFK["Apache Kafka (or Local Event Bus)"]
    RDS["Redis (Cache, Presence, Rate Limit)"]
    ML["Python FastAPI ML Service (:8090)"]

    UI <-->|"REST + STOMP /ws"| BE
    SF -->|"HTTP Telemetry & Alerts"| SEC
    GH -->|"Signed Webhooks"| SEC
    CORE <--> DB
    CORE --> OB --> KFK
    CORE <--> RDS
    CORE <-->|"Typed JSON /ml/v1/*"| ML
    WS --> UI
```

---

## 3. Spring Boot Modular Monolith Boundaries

Existing classes in `com.liveops.{config,security,domain,repository,service,web}` are being incrementally refactored into **16 vertical modules** under `com.liveops.modules.*` (all cross-module calls go through service interfaces or domain events, never cross-module repository access):

| Module | Responsibility |
|---|---|
| `identity` | Registration, login, JWT issuance/validation, refresh/API-key principal resolution |
| `organizations` | Tenants, teams, memberships, RBAC roles (`ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, `VIEWER`) |
| `applications` | Logical applications grouping services + ingestion API key issuance & rotation |
| `services` | Monitored services, HTTP health probes (Java 21 virtual threads), service dependency DAG |
| `telemetry` | Metric sample ingestion (`latency`, `error_rate`, `rps`, `db_pool_pct`, `queue_depth`), structured logs |
| `anomaly` | Baseline profiling, ML anomaly client, deterministic fallback when training samples are insufficient |
| `alerts` | Idempotent alert ingestion, Alertmanager adapter, deduplication, escalation & notification policies |
| `incidents` | Incident lifecycle (`OPEN` → `ACKNOWLEDGED` → `RESOLVED`), optimistic locking, SLA deadlines, timeline |
| `collaboration` | Tenant-isolated STOMP WebSocket room, chat, investigation notes, responder presence |
| `intelligence` | Structured fingerprints, historical similarity retrieval, root-cause ranking, engineer feedback |
| `remediation` | Runbooks, allowlisted actions, approval workflow, before/after health verification, audit trail |
| `experiments` | Incident-to-failure-scenario generation, engineer review, isolated staging experiment runner |
| `deployments` | GitHub commit/PR/release analysis, change-to-incident matching, `PASS`/`WARN`/`BLOCK` risk gate |
| `analytics` | MTTA, MTTR, uptime %, SLA compliance, recurrence rate, regression coverage, release risk history |
| `integrations` | GitHub webhook verification, Transactional Outbox relay, Kafka producer/consumer |
| `audit` | Immutable security & operational audit trail (`auth`, `rbac`, `api_keys`, `approvals`, `deployments`) |

---

## 4. Synchronous vs. Asynchronous Boundaries

| Operation | Execution Model | Rationale |
|---|---|---|
| Auth, RBAC, CRUD, Incident state transitions | **Synchronous REST + ACID DB TX** | Caller needs immediate validation, optimistic lock check, and committed state |
| Health check HTTP probing | **Async Virtual Threads** (`Executors.newVirtualThreadPerTaskExecutor()`) | Non-blocking parallel probes across hundreds of endpoints |
| Telemetry & Alert ingestion | **Synchronous validate + idempotent persist → Async anomaly/Kafka** | Fast `202 Accepted` ingestion without blocking on downstream ML or notifications |
| Outbox → Kafka relay | **Asynchronous Scheduled Relay** (`OutboxService`) | Guarantees DB state and Kafka events never diverge if broker is momentarily down |
| Outbound Slack/Webhook notifications | **Async Virtual Threads** | Slow external endpoints never stall incident mutations |
| Staging regression experiment run | **Asynchronous Job with strict timeout & allowlist** | Experiments run safely with bounded duration and real-time STOMP status updates |

---

## 5. Frontend Architecture (`frontend/`)

* **Implemented Stack:** React 18, TypeScript, Vite, CSS design tokens (`1.PNG` obsidian `#121216`, charcoal `#1f2026`, pink `#ec2770`, blue `#1b73f3`), `#/...` hash-synchronized workspace routing across all **22 views**, grouped responsive navigation sidebar, interactive SVG telemetry & reliability charts backed by real APIs, and STOMP `@stomp/stompjs` WebSocket client with auto-reconnect delta sync.
* **Layout Strategy:** Retains the `1.PNG` floating pill topbar and bento overview on `#/overview` (plotted with real backend analytics & explicit empty states), while adapting operational views (Alerts, Incident Queue/Details/Live Room, Historical Archive, Intelligence, Regression Scenarios & Experiment Execution, Deployment Risk & GitHub Integrations, Safe Remediation & Runbooks, Filtered Reliability Analytics, Organization Settings, Teams & Users, and Paginated Audit Logs) cleanly with responsive breakpoints.

---

## 6. Python ML Service Architecture (`ml-service/`)

* Runs as a standalone FastAPI process (`:8090`) communicating strictly over versioned JSON REST (`/ml/v1/*`) with Spring Boot (`LIVEOPS_ML_ENV=production` fail-closes on missing `LIVEOPS_ML_SHARED_SECRET`).
* Uses `scikit-learn` (`Hybrid IsolationForest + OneClassSVM`, `TfidfVectorizer`, `AgglomerativeClustering`, calibrated `LogisticRegression`), `numpy`, and `joblib` for versioned model artifacts (`models/v1/`).
* Every endpoint returns `model_version`, `confidence` / `uncertainty`, `contributing_features`, and `fallback_used`. Spring Boot enforces deterministic rule fallbacks if ML is unreachable or reports insufficient data.

---

## 7. ShopFlow Simulator Architecture (`shopflow/`)

* Standalone lightweight FastAPI service (`:8095`) simulating **Order**, **Payment**, **Inventory**, **Background Queue Worker**, and a **DB Connection Pool**.
* Exposes `/health`, `/metrics`, business endpoints (`/orders`), and fault-injection controls (`latency`, `http_500`, `gateway_timeout`, `db_pool_exhaustion`, `retry_storm`, `queue_backlog`, `release_version` toggle `v1`/`v2-bad-retry`/`v3-fixed-retry`).
* Pushes real telemetry & alerts to LiveOps using an **Ingestion API Key** over HTTP—never touching the LiveOps database.

---

## 8. Closed-Loop Incident-to-Prevention Workflow

```mermaid
sequenceDiagram
    participant SF as ShopFlow (:8095)
    participant BE as LiveOps Backend (:8080)
    participant ML as ML Service (:8090)
    participant ENG as Engineer (UI :5173)

    SF->>BE: Telemetry + Alert (retry storm -> DB pool 98%)
    BE->>ML: POST /ml/v1/anomaly/detect
    ML-->>BE: Anomaly score 0.91 + top contributing features
    BE->>BE: Create Incident + Outbox + STOMP broadcast
    BE->>ML: POST /ml/v1/incidents/similar & root-cause
    ML-->>BE: Ranked candidates + historical matches
    ENG->>BE: Approve & run Remediation (reduce retry / reset pool)
    BE->>SF: Execute allowlisted remediation action
    BE->>BE: Verify before/after health -> Resolve Incident
    BE->>ML: POST /ml/v1/scenarios/generate
    ML-->>BE: Structured FailureScenario draft
    ENG->>BE: Review, approve & execute Staging Experiment
    BE->>SF: Inject controlled fault against staging target
    BE-->>BE: Save verified regression test to Prevention Suite
    ENG->>BE: Submit later Deployment (v2-bad-retry)
    BE->>ML: POST /ml/v1/deployments/risk-score
    BE->>SF: Run matched verified regression experiments
    BE-->>ENG: Evidence-backed BLOCK / WARN / PASS decision
```

---

## 9. Deployment-Risk Calculation Inputs & Outputs

* **Inputs:** Changed service IDs, changed files/config keys (e.g., `retry`, `pool`, `timeout`), matched historical incidents, recurrence risk probability, verified regression experiment results (`REPRODUCED` vs `PASSED`), and organization `DeploymentPolicy` thresholds.
* **Outputs:** Deterministic decision (`PASS`, `WARN`, or `BLOCK`), numeric risk score (`0`–`100`), uncertainty note, list of matched historical incidents, executed experiment results, and exact policy rules triggered.

---

## 10. Event, Cache & Messaging Contracts

### Kafka Topics (Transactional Outbox Relayed)
| Topic | Key | Event Types | Consumer |
|---|---|---|---|
| `liveops.telemetry` | `serviceId` | `METRIC_INGESTED`, `ANOMALY_DETECTED` | Telemetry/Anomaly consumer |
| `liveops.alerts` | `tenantId:fingerprint` | `ALERT_RECEIVED`, `ALERT_CORRELATED` | Alert processor / Audit |
| `liveops.incidents` | `incidentId` | `INCIDENT_CREATED`, `INCIDENT_ACKNOWLEDGED`, `INCIDENT_ESCALATED`, `INCIDENT_RESOLVED`, `SLA_BREACHED` | Notifications, Intelligence indexer |
| `liveops.experiments` | `experimentRunId` | `EXPERIMENT_STARTED`, `EXPERIMENT_COMPLETED`, `DEPLOYMENT_EVALUATED` | Deployment gate & Analytics |

### Redis Usage
* **Presence:** `liveops:presence:{tenantId}:{userId}` (45s TTL)
* **STOMP Fan-Out:** Pub/Sub channel `liveops:stomp:broadcast`
* **Rate Limiting:** Sliding-window/token-bucket counters `liveops:ratelimit:{keyOrIp}` (in-memory fallback when Redis disabled)
* **Short-Lived Cache:** Service baseline stats & active fingerprint lookup cache

### WebSocket / STOMP Contracts
* Endpoint: `/ws` (JWT required in `CONNECT` `Authorization: Bearer ...` header; validated by `StompJwtChannelInterceptor`).
* Tenant-scoped broadcast topics (cross-tenant `SUBSCRIBE` rejected with `AccessDeniedException`):
  * `/topic/tenants/{tenantId}/incidents` — `RealtimeIncidentMessage` (`action`, `incident`, `latestEvent`)
  * `/topic/tenants/{tenantId}/incidents/{incidentId}/chat` — `IncidentEventView`
  * `/topic/tenants/{tenantId}/services` — `ServiceView`
  * `/topic/tenants/{tenantId}/telemetry` — live metric/anomaly snapshots
  * `/topic/tenants/{tenantId}/experiments` — experiment & deployment evaluation progress
