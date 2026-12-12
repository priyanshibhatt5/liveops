# LiveOps — AI-Assisted, Closed-Loop Incident Response & Failure-Aware Deployment Intelligence

![Java](https://img.shields.io/badge/Java-21%20LTS-007396?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-6DB33F?style=flat-square&logo=springboot)
![React](https://img.shields.io/badge/React-18%20%2B%20TypeScript-61DAFB?style=flat-square&logo=react)
![Python](https://img.shields.io/badge/Python-3.12%20FastAPI%20%2B%20scikit--learn-3776AB?style=flat-square&logo=python)
![Database](https://img.shields.io/badge/Flyway-V1--V13%20PostgreSQL%20%2F%20H2-336791?style=flat-square&logo=postgresql)

**LiveOps** is a full-stack, multi-tenant reliability engineering platform that connects live application observability and real-time incident response directly to automated regression prevention and failure-aware release gating.

Instead of treating an incident as finished when the alert clears, LiveOps captures failure evidence as structured engineering knowledge, converts resolved incidents into isolated verification scenarios, and automatically tests future Pull Requests and deployments before they reintroduce past outages.

---

## The Closed-Loop Reliability Lifecycle

```mermaid
flowchart LR
    A[Service Telemetry & OTel / Prom] --> B[Anomaly Detection & Alert Correlation]
    B --> C[Auto Incident & STOMP War Room]
    C --> D[ML Similarity & Root-Cause Ranking]
    D --> E[Incident Resolution]
    E --> F[Candidate Regression Scenario]
    F --> G[Engineer Review & Isolated Staging Run]
    G --> H[Verified Regression Library]
    I[GitHub PR / Commit / Release] --> J[Changed Config & Service Impact]
    H --> J
    J --> K{Policy Release Decision}
    K -->|PASS| L[Safe to Deploy]
    K -->|WARNING / BLOCK| M[Evidence-Backed Hold]
```

### Signature Workflow Example
> Previously, `payment-service` suffered **database connection pool exhaustion** during **payment gateway timeouts** triggered by unbounded retries.
> 1. LiveOps stores the resolved incident signature, telemetry evidence, and a verified `PAYMENT_TIMEOUT` scenario in the regression library.
> 2. Later, a pull request modifies `services/payment/retry-policy.yml` or `config/payment-pool.properties`.
> 3. LiveOps verifies the signed GitHub webhook, flags the `RETRY_POLICY` / `CONNECTION_POOL` config modification, retrieves the matched outage, runs the verified scenario against an isolated **ShopFlow** staging target, measures `Before → During → After` latency/error recovery, and produces an evidence-backed **`PASS`**, **`WARNING`**, or **`BLOCK`** decision enforced by configurable organization policy.

---

## System Architecture

```mermaid
flowchart TB
    subgraph Client
        UI[React 18 + TypeScript Console :5173]
    end

    subgraph Core["LiveOps Spring Boot Modular Monolith (:8080)"]
        API[REST Controllers /api/v1 & STOMP /ws]
        SEC[JWT + RBAC + SHA-256 API Keys + HMAC]
        MODS[Identity, Orgs, Apps, Telemetry, Alerts, Incidents, Collaboration, Intelligence, Experiments, Deployments, Audit]
        OUTBOX[Transactional Outbox & DLQ Replay]
    end

    subgraph ML["Python ML Engine (:8090)"]
        SK[FastAPI + scikit-learn: IsolationForest, TF-IDF, AgglomerativeClustering, LogisticRegression]
    end

    subgraph Target["Demo Target System (:8095)"]
        SF[ShopFlow E-Commerce Simulator: Order, Payment, Inventory, DB Pool, Worker]
    end

    subgraph Infra
        DB[(PostgreSQL / H2 PostgreSQL-Mode + Flyway V1–V13)]
        KF[Apache Kafka]
        RD[Redis]
    end

    UI <-->|REST & STOMP WebSocket| API
    Core --> DB
    Core <--> KF
    Core <--> RD
    MODS <-->|HTTP/1.1 + Circuit Breaker| SK
    MODS <-->|Allowlisted Isolated Faults & Health Probes| SF
    SF -->|Metrics, Logs, Alertmanager Webhooks| API
```

---

## Core Capabilities

### 1. Multi-Tenant Identity, RBAC & Security
- **Tenant Isolation:** Every query, WebSocket subscription, API key, regression scenario, and deployment assessment is strictly scoped to `tenant_id`.
- **Authentication & RBAC:** Stateless JWT + SHA-256 hashed refresh tokens (`lo_rt_*`) with atomic rotation and revocation across four roles: `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, and `VIEWER`.
- **Ingestion Credentials:** SHA-256 hashed `X-LiveOps-Key` API keys (raw secret displayed once at issuance), supporting zero-downtime key rotation and revocation.
- **Secrets & Perimeter:** AES-256-GCM encryption at rest for GitHub tokens, HMAC-SHA256 webhook signature verification (`X-Hub-Signature-256`), outbound SSRF URL validation, correlation IDs (`X-Correlation-Id`), immutable audit logs, and sliding-window rate limiting.

### 2. Observability, Alert Correlation & Live Incident Room
- **Ingestion Pipelines:** Single & chunked batch metric/log REST ingestion, OpenTelemetry OTLP-JSON metrics/logs, Prometheus `0.0.4` text scraping & parsing, and idempotent Alertmanager v4 webhooks (`firing` → `resolved`).
- **Incident Lifecycle Engine:** Validated state machine (`OPEN` → `ACKNOWLEDGED` → `INVESTIGATING` → `RESOLVED` + `reopen`), deterministic fingerprinting, correlation windows, severity calculation, escalation policies, SLA breach tracking, transactional outbox, and Dead-Letter Queue (DLQ) replay.
- **Real-Time War Room:** Authenticated STOMP over WebSocket (`/ws`) enforcing tenant and incident access (`VIEWER` write guard), persistent room events with `client_message_id` idempotency, Redis/in-memory presence tracking with heartbeat & stale cleanup, optimistic-locked shared investigation notes (`@Version`), and `?after=` delta catch-up on reconnect.

### 3. AI/ML Intelligence Engine ([`ml-service/`](ml-service/))
Six independent FastAPI + `scikit-learn` pipelines with strict Pydantic validation, explicit input/output schemas, circuit breaking, and transparent Java fallbacks when ML is disabled or unavailable:
1. **Anomaly Detection:** `IsolationForest` evaluating latency, error rate, request volume, DB pool saturation, and worker queue depth (preserving live Z-score fallback).
2. **Incident Fingerprinting & Clustering:** SHA-256 structural hashing + TF-IDF cosine vectorization + `AgglomerativeClustering` across alerts, logs, and service signatures.
3. **Historical Incident Retrieval:** Ranked past incidents enriched with shared tokens, supporting evidence, and resolution notes + engineer helpfulness feedback persistence.
4. **Evidence-Based Root-Cause Ranking:** Combines service dependency topology, anomalies, logs, alerts, recent commits, and historical matches without conflating correlation with proof.
5. **Conservative Recurrence Risk:** Logistic regression (`sufficientData`) paired with transparent `RULE_BASED_HEURISTIC` scoring and `insufficientData` reporting when sample history is sparse.
6. **Hybrid Release Risk Scoring:** Combines historical matches, risky file tokens, active anomalies, and regression test outcomes against organization policy thresholds.

<details>
<summary><strong>Model Evaluation Snapshot (<code>ml-v1.0.0</code> on held-out episode-split ShopFlow data)</strong></summary>

Evaluated using `GroupShuffleSplit` by independent `episode_id` to prevent telemetry leakage (`seed=42`, `syntheticShopFlowEvaluation=true` — reflects held-out synthetic ShopFlow fault-injection episodes, not production accuracy):

| Pipeline | Key Metrics | Notes |
| --- | --- | --- |
| **Anomaly Detection (`IsolationForest`)** | Precision `0.8818` · Recall `0.8083` · F1 `0.8435` · FPR `0.0417` · ROC-AUC `0.9112` · PR-AUC `0.8895` | `100%` recall on `db_pool_exhaustion`, `latency_spike`, `payment_timeout`, `retry_storm`; `0.0417` on `queue_backlog` (`432` test samples across `18` held-out episodes) |
| **Similarity & Root-Cause Ranking** | Top-1 `1.0` · Top-3 `1.0` | TF-IDF vocabulary `107` tokens across `6` similarity queries and `4` causal dependency scenarios |
| **Recurrence Risk (`LogisticRegression`)** | Precision `0.9444` · Recall `0.8947` · F1 `0.9189` · ROC-AUC `0.9641` · Brier `0.0788` | Trained/tested on `140` / `60` independent synthetic episodes |

</details>

### 4. Incident-to-Regression Prevention Engine (`V11`)
- Converts **`RESOLVED`** incidents into structured candidate scenarios capturing source incident, target service, preconditions, selected telemetry metrics/events, resource limits, hard timeout bounds (`5–120s`), cleanup procedure, and verification criteria.
- Supports **immutable versioning** (`failure_scenario_versions`), **engineer review & approval** (`CANDIDATE` → `APPROVED` → `VERIFIED`), and **scenario cloning** for cross-service reuse.
- Executes **strictly allowlisted fault actions only** (`SERVICE_LATENCY`, `HTTP_FAILURE`, `PAYMENT_TIMEOUT`, `QUEUE_BACKLOG`, `DB_POOL_STRESS`)—never arbitrary shell commands and never targeting `PRODUCTION`.
- Guarantees cleanup via per-service execution locks, timeout cancellation, manual abort (`POST .../cancel`), and `finally`-block `/faults/reset` verification, recording `Before → During → After` deltas.

### 5. Failure-Aware Deployment Intelligence (`V12`)
- **GitHub Integration:** Supports OAuth code exchange, GitHub App/token connections with scope checking (`CONNECTED`, `INCOMPLETE_PERMISSIONS`, `TOKEN_MISSING`, `UNAUTHORIZED`), and idempotent HMAC-SHA256 webhooks (`pull_request`, `push`, `release`, `deployment`).
- **Change & Config Impact:** Fetches modified files, resolves affected services and dependencies, and flags reliability-sensitive configuration changes (`retry`, `backoff`, `timeout`, `pool`, `hikari`, `db`, `migration`, `payment`, `queue`).
- **Policy-Enforced Decisions (`PASS`, `WARNING`, `BLOCK`):** Runs matched regression scenarios in isolated staging, blends deterministic + optional ML risk without ever blocking solely on an ML score, never claims a release was experiment-tested unless an experiment actually ran, and records full audit & evidence reports.

### 6. Safe Remediation Engine (`V13`)
- **Allowlisted Action Handlers & Schemas:** Executes strictly allowlisted non-production handlers (`RESTART_DEMO_SERVICE`, `PAUSE_CONTROLLED_WORKER`, `CLEAR_CONTROLLED_TEST_QUEUE`, `SCALE_DEMO_WORKER`, `SIMULATED_ROLLBACK`, `DIAGNOSTIC_HEALTH_CHECK`) with typed schema bounds—never arbitrary AI-generated shell commands.
- **RBAC, Approvals & Concurrency:** Enforces `ORGANIZATION_OWNER` / `ADMIN` explicit approval gates for high-risk actions, per-service concurrency locks (`409 Conflict`), bounded safe retries (`0–3`), hard timeouts (`5–120s`), and runtime cancellation.
- **Independent Recovery Verification & Rollback:** Never equates HTTP `200` with recovery—captures before/after target health and error rates, records success/failure statistics, and supports reversible action rollback (e.g., scaling replicas back or resuming workers).

### 7. Reliability Analytics & 22-Page Engineering Console
- **Real Database-Backed Analytics (`GET /api/v1/analytics/reliability`):** Computes incident frequency, MTTA/MTTR by severity, per-service availability, recurring incident fingerprints, anomaly detection rate, false-positive & operator helpfulness ratios, RCA ranking performance, regression suite coverage, experiment pass trend, and deployment risk history.
- **Multi-Dimensional Filtering & Isolation:** Filter across date range (`from`/`to`), Application, Service, Severity, and Organization (`403` enforced on cross-organization access).
- **Complete 22-View UI Architecture:** Responsive dark bento interface with grouped sidebar navigation, URL hash synchronization, search & pagination across queues/logs, and loading/error/empty states covering Authentication, Onboarding, Main Dashboard, Applications, Services, Topology, Telemetry/Health, Alerts, Incident List/Details/Live Room, Historical Incidents, Intelligence Centre, Regression Scenarios, Experiment Execution, Deployment Risk, GitHub Integrations, Remediation & Runbooks, Reliability Analytics, Organization Settings, Teams & Users, and Audit Logs.

---

## Repository Structure

```text
liveops/
├── backend/                     # Java 21 + Spring Boot modular monolith (:8080)
│   ├── src/main/java/com/liveops/
│   │   ├── modules/
│   │   │   ├── shared/          # OpenAPI, CorrelationIdFilter, Sliding Rate Limiter
│   │   │   ├── identity/        # Refresh tokens, Auth mappers
│   │   │   ├── organizations/   # Multi-tenant orgs, teams & memberships
│   │   │   ├── applications/    # Apps & SHA-256 X-LiveOps-Key credentials
│   │   │   ├── telemetry/       # Batch metrics/logs, OTLP, Prometheus, retention purge
│   │   │   ├── anomaly/         # IsolationForest integration & Z-score fallback
│   │   │   ├── alerts/          # Alertmanager v4, dedup, grouping, severity calculation
│   │   │   ├── collaboration/   # STOMP incident war room, presence, shared notes
│   │   │   ├── intelligence/    # ML client, circuit breaker, snapshots & feedback
│   │   │   ├── experiments/     # Incident-to-Regression scenarios & isolated runner
│   │   │   ├── deployments/     # GitHub OAuth/webhooks, change impact & policy gate
│   │   │   ├── remediation/     # Allowlisted recovery, approvals, retries, rollback & health check
│   │   │   ├── analytics/       # Filtered 11-metric reliability & deployment analytics API
│   │   │   └── audit/           # Tenant-scoped immutable audit logs
│   │   └── domain|repository|security|service|web/
│   └── src/main/resources/db/migration/   # Flyway V1–V13 SQL migrations
├── frontend/                    # React 18 + TypeScript + Vite console (:5173)
├── ml-service/                  # FastAPI + scikit-learn inference & training (:8090)
├── shopflow/                    # FastAPI 5-component fault simulator (:8095)
├── infrastructure/              # Local scripts & AWS deployment guide
├── monitoring/                  # Prometheus & Grafana configuration
├── loadtest/                    # k6 performance scripts
├── docs/                        # Detailed engineering documentation
├── .github/workflows/ci.yml     # Automated CI pipeline
└── docker-compose.yml           # Full Docker stack (Postgres, Redis, Kafka, Obs)
```

---

## Quick Start

### Option A: Lightweight Local Mode (~4 GB RAM, No Docker Required)
LiveOps runs smoothly on resource-constrained machines using H2 (PostgreSQL compatibility mode), in-process events, and in-memory coordination:

1. **Start Backend (`http://localhost:8080`)**
   ```powershell
   cd D:\liveops\backend
   $env:JAVA_TOOL_OPTIONS="-Xms128m -Xmx512m"
   .\mvnw.cmd spring-boot:run -o
   ```
2. **Start Frontend (`http://127.0.0.1:5173`)**
   ```powershell
   cd D:\liveops\frontend
   npm install
   npm run dev -- --host 127.0.0.1
   ```
   *(Or launch both together via `.\infrastructure\scripts\start-local.ps1`.)*
3. **Optional: Python ML Service (`http://127.0.0.1:8090`)**
   ```powershell
   cd D:\liveops\ml-service
   python -m uvicorn app.main:app --host 127.0.0.1 --port 8090
   ```
   Set `LIVEOPS_ML_ENABLED=true` on the backend to route anomaly detection, clustering, and release risk calls to FastAPI.
4. **Optional: ShopFlow Fault Simulator (`http://127.0.0.1:8095`)**
   ```powershell
   cd D:\liveops\shopflow
   python -m uvicorn app.main:app --host 127.0.0.1 --port 8095
   ```

### Option B: Full Containerized Stack (Docker / PostgreSQL / Redis / Kafka)
Copy `.env.example` to `.env` and replace **all** placeholder secrets (`LIVEOPS_JWT_SECRET`, `LIVEOPS_ENCRYPTION_KEY`, `LIVEOPS_ML_SHARED_SECRET`, `SPRING_DATASOURCE_PASSWORD`, `GF_SECURITY_ADMIN_PASSWORD` — non-local profiles fail startup on missing/template secrets), then run:
```bash
docker compose --profile demo --profile observability up --build
```
- **API Docs (Swagger UI):** `http://localhost:8080/swagger-ui.html`
- **Actuator Health & Prometheus:** `http://localhost:8080/actuator/health`, `http://localhost:8080/actuator/prometheus`

### Clean Shutdown
- **Local Mode:** Press `Ctrl+C` in each active service terminal (`uvicorn`, `mvnw.cmd`, `npm run dev`). On Windows, terminate any detached Java/Node/Python processes started via `start-local.ps1` using Task Manager or `Stop-Process` on the launched window PIDs.
- **Docker Compose Mode:**
  ```bash
  docker compose --profile demo --profile observability down
  ```
  *(Append `-v` only if you intentionally want to wipe local PostgreSQL persistent volumes.)*

---

## Verification & Test Coverage

All suites below have been executed directly in this repository:

| Component | Command | Observed Result |
| --- | --- | --- |
| **Backend (`backend/`)** | `.\mvnw.cmd test -o` | `Tests run: 29, Failures: 0, Errors: 0, Skipped: 1` (`BUILD SUCCESS`, `04:07 min`). Covers Identity, RBAC & Fail-Closed Production Secret Validation / Key Rotation, Multi-Tenant Isolation, Authenticated Telemetry/Alertmanager Webhooks, Outbox & Kafka, Incident State Machine, STOMP Incident Room, ML Fallbacks, Incident-to-Regression Engine, GitHub Release Gate, Safe Remediation, and Filtered Reliability Analytics (`PostgresTestcontainersTest` skips locally when Docker is unavailable and runs in CI). |
| **Frontend (`frontend/`)** | `npm test && npm run build && npm run test:e2e` | `3/3` unit/contract tests (`1454.38ms`), `tsc -b && vite build` (`✓ built in 19.54s`), and **Playwright Chrome E2E (`1 passed` in `1.0m` / `2.1m` total)** covering registration/login, apps/services, alerts/incidents, live STOMP chat/notes, remediation approval, regression verification, deployment risk, & all secondary panels. |
| **ML Service (`ml-service/`)** | `python -m unittest discover -s tests -v` | `Ran 14 tests in 4.271s - OK` (`ml-v1.1.0`: `Hybrid IsolationForest + OneClassSVM` achieving `1.0000` `queue_backlog` recall on held-out episodes, gradual queue tolerance `q<=4`, production auth guard, auto-recovery on pickle mismatch, clustering, recurrence & release risk). |
| **ShopFlow (`shopflow/`)** | `python -m unittest discover -s tests -v` | `Ran 5 tests in 0.407s - OK` (component health, Prometheus metrics, `SHOPFLOW_ENV=production` fault guard, controlled fault injection, `X-LiveOps-Key`-authenticated Alertmanager shipping, & reset). |
| **Full 23-Step E2E** | Cross-stack (`:18080` / `:18090` / `:18095`) | `23/23` closed-loop steps passed (org/ShopFlow registration, `payment_timeout` injection, ML `IsolationForest`, idempotent Alertmanager auto-incident, 2-session STOMP collaboration, approval-gated remediation & health recovery, regression scenario verification, signed GitHub PR release risk `WARNING`). See [TESTING.md](docs/TESTING.md). |

---

## Documentation Index

- [**DEVELOPER_HANDOVER.md**](docs/DEVELOPER_HANDOVER.md) — Full developer onboarding, module-by-module Java deep dive, DB `V1`–`V13` ER reference & 7 core E2E code workflows
- [**ARCHITECTURE_DEEP_DIVE.md**](docs/ARCHITECTURE_DEEP_DIVE.md) — Runtime topologies, AI/ML design, synthetic benchmark caveats & technology trade-off comparison matrix
- [**DEMO_RUNBOOK.md**](docs/DEMO_RUNBOOK.md) — Resource-conscious Windows (~4 GB RAM) live demonstration procedure, fault walkthrough, shutdown & troubleshooting
- [**INTERVIEW_PREPARATION.md**](docs/INTERVIEW_PREPARATION.md) — 80 technical & project-defense questions grounded directly in LiveOps classes and SQL schemas
- [**ARCHITECTURE.md**](docs/ARCHITECTURE.md) — System design, modular monolith boundaries, sync vs async workflows
- [**DATABASE_DESIGN.md**](docs/DATABASE_DESIGN.md) — Schema & Flyway migration reference (`V1`–`V13`)
- [**API_DOCUMENTATION.md**](docs/API_DOCUMENTATION.md) — Versioned REST & ML endpoints and auth contracts
- [**WEBSOCKET_PROTOCOL.md**](docs/WEBSOCKET_PROTOCOL.md) — STOMP topics, room presence, and reconnect delta catch-up
- [**ML_DESIGN.md**](docs/ML_DESIGN.md) — Feature schemas, leakage prevention, evaluation reports & sample requests
- [**SECURITY.md**](docs/SECURITY.md) — Tenant isolation, encryption, RBAC, rate limiting, and non-prod guards
- [**TESTING.md**](docs/TESTING.md) — Automated tests, 23-step closed-loop E2E verification, security probes & measured performance benchmarks
- [**INTEGRATION_GUIDE.md**](docs/INTEGRATION_GUIDE.md) — Connecting services via OpenTelemetry, Prometheus & ShopFlow
- [**DECISIONS.md**](docs/DECISIONS.md) — Key architectural trade-offs and design rationales
- [**IMPLEMENTATION_STATUS.md**](docs/IMPLEMENTATION_STATUS.md) — Detailed feature tracking and latest verified test logs
