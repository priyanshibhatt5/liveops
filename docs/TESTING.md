# LiveOps — Testing, Verification & Performance Report

This document summarizes the automated tests, end-to-end closed-loop scenarios, security checks, and measured runtime performance on this codebase.

---

## 1. Automated Test Suites

### A. Backend (Java 21 + Spring Boot — `backend/`)
Executed via `.\mvnw.cmd test -o`:
- **Active Local Summary:** `Tests run: 29, Failures: 0, Errors: 0, Skipped: 1` (`BUILD SUCCESS`, `04:07 min`). `PostgresTestcontainersTest` skips locally when Docker is unavailable via `disabledWithoutDocker = true`, and runs in CI on `ubuntu-latest`.

| Test Class | Tests | Scope Covered |
| --- | ---: | --- |
| `AlertEngineAndLifecycleTest` | 1 | Alert grouping, correlation windows, severity calculation & incident state machine |
| `DeploymentIntelligenceIntegrationTest` | 2 | GitHub OAuth/webhooks (including `403` when webhook secret missing), config sensitivity, matched outages, staging test gate (`PASS`/`WARNING`/`BLOCK`, non-`PASS` invariant when experiment fails) |
| `ExperimentVerificationEvaluatorTest` | 1 | Regression before/during/after delta & cleanup verification logic |
| `GitHubRunbookAndNotificationsTest` | 1 | HMAC GitHub webhook verification, runbook CRUD/execution, notification dispatch |
| `IdentityAndOrganizationTest` | 1 | Registration, login, BCrypt hashing, JWT expiry/refresh rotation, org member RBAC & cross-tenant rejection |
| `IncidentIntelligenceIntegrationTest` | 1 | ML/fallback anomaly detection, snapshots, similarity feedback & release-risk integration |
| `IncidentRoomIntegrationTest` | 1 | Live STOMP/REST collaboration, presence join/leave, shared notes optimistic lock conflict (`409`) |
| `KafkaOutboxIntegrationTest` | 1 | Embedded Kafka broker relay, outbox publish, consumer duplicate idempotency & DLQ replay |
| `LiveopsBackendApplicationTests` | 1 | Full Spring Boot application context boot & Flyway (`V1`–`V13`) migration check |
| `LiveopsIntegrationTest` | 1 | End-to-end health checks, blast radius dependencies, multi-tenant API isolation, authenticated `/api/webhooks/alerts/{serviceKey}` (`401`/`403`/`202`) |
| `OtelPrometheusAndServiceConfigTest` | 1 | OTLP-JSON ingestion, Prometheus 0.0.4 exposition parsing & service metadata |
| `OutboxAndSlaTest` | 1 | Outbox tenant-scoped relay isolation, retries, dead-letter capture & SLA breach timer evaluation |
| `Phase2ModulesIntegrationTest` | 1 | Applications, teams, SHA-256 `X-LiveOps-Key` issuance/rotation/revocation & audit logs |
| `PostgresTestcontainersTest` | 1 (Skipped locally) | Real PostgreSQL 16 Testcontainers Flyway (`V1`–`V13`) + policy/scenario/runbook check |
| `ProductionSecurityAndRotationTest` | 2 | Fail-fast `postgres`/`prod` secret validation, SSRF guard & JWT/AES zero-downtime key rotation |
| `RateLimiterTest` | 2 | Sliding-window request throttling & `429 Retry-After` enforcement |
| `RegressionPreventionIntegrationTest` | 3 | Resolved-incident scenario generation, versioning, approval, isolated execution, cancellation & cleanup |
| `ReliabilityAnalyticsIntegrationTest` | 1 | 11-metric analytics query, date/app/service/severity/org filters (`400`/`403`) & tenant isolation |
| `SafeRemediationIntegrationTest` | 2 | Allowlist bounds, Owner/Admin approval RBAC, `409` concurrency lock, timeout, cancellation & rollback |
| `StompJwtChannelInterceptorTest` | 3 | WebSocket `CONNECT` JWT auth & cross-tenant `/topic/tenants/*` subscription block |
| `TelemetryAndAlertIngestionTest` | 1 | Batch metrics/logs (`202`/`207`), `X-LiveOps-Key` & `Bearer lo_live_*` Alertmanager auth (`401`/`403`/`202`), cross-tenant/app isolation & Alertmanager idempotency |

### B. Python ML Service (`ml-service/`)
Executed via `python -m unittest discover -s tests -v`: **`Ran 14 tests in 4.271s - OK`**
- Validates `GroupShuffleSplit` episode-level train/test isolation (zero episode leakage).
- Validates synthetic dataset generation (`1440` telemetry rows / `60` episodes, `200` recurrence episodes, `seed=42`).
- Validates **Before (`ml-v1.0.0`, `IsolationForest`):** `P=0.8818, R=0.8083, F1=0.8435, FPR=0.0417, queue_backlog Recall=0.0417 (1/24)` vs **After (`ml-v1.1.0`, `Hybrid IsolationForest + OneClassSVM(rbf)`):** `P=0.9836, R=1.0000, F1=0.9917, FPR=0.0064, queue_backlog Recall=1.0000 (24/24)` and gradual backlog growth threshold (`q >= 6` flagged, `q <= 4` tolerated).
- Validates explicit `insufficientData=true` behavior (`< 20` baseline points for anomaly, `< 5` total or `< 2` resolved for recurrence, `0` history remediation ranking).
- Verifies shared secret `X-LiveOps-ML-Secret`, admin key, `LIVEOPS_ML_ENV=production` startup fail-closed guard, automatic `sklearn` version-mismatch/corrupt-pickle retrain recovery, fingerprint normalization, TF-IDF similarity clustering, and persisted `eval_report.json` (`ml-v1.1.0`, `sklearnVersion=1.9.1`, `syntheticShopFlowEvaluation=true`).

### C. ShopFlow Simulator (`shopflow/`)
Executed via `python -m unittest discover -s tests -v`: **`Ran 5 tests in 0.407s - OK`**
- Verifies 5-component health probes, Prometheus `/metrics`, demo fault-injection flag protection (`403` when disabled or when `SHOPFLOW_ENV=production`), reversible fault injection/reset across all 7 profiles, and real HTTP telemetry + `X-LiveOps-Key`-authenticated Alertmanager shipping.

### D. Frontend & Playwright Browser E2E (`frontend/`)
Executed via `npm test && npm run build`: **`3/3` unit/contract tests passed (`1454.38ms`)**, **`tsc -b && vite build` passed (`19.54s`)**.
Executed via `npm run test:e2e` ([e2e/closed-loop.spec.ts](file:///D:/liveops/frontend/e2e/closed-loop.spec.ts) in headless Chrome with managed ShopFlow `:8095`, Backend `:8080`, Vite `:5173`): **`1 passed (1.0m test / 2.1m total)`**.
- Verifies full UI registration + logout/login round-trip, application & `X-LiveOps-Key` issuance, service registration, Alertmanager firing alert → incident acknowledge, STOMP live incident room chat + shared notes, Engineer-requested / Owner-approved `RESTART_DEMO_SERVICE` remediation recovery, incident resolution → regression scenario approval/execution (`VERIFIED` / `PASSED`), staging release risk evaluation (`WARNING`), plus navigation & error-free rendering across Metrics & Health, Service Topology, Historical Incidents, Intelligence Centre, Reliability Analytics, Organization Settings, Teams & Users, Audit Logs, and Main Dashboard timeframes (`0` JS errors, `0` HTTP `>= 500`).

---

## 2. Full 23-Step End-to-End Closed-Loop Verification (`verify_subprompt11_e2e.mjs`)

Verified against live running processes (**Backend `:18080` + ML Service `:18090` + ShopFlow `:18095`** with `LIVEOPS_ML_ENABLED=true`):
1. Organization registration (`ShopFlow Prod Org`) + Engineer invite + isolated Tenant B registration: **PASS**
2. ShopFlow Application registration + SHA-256 `X-LiveOps-Key` issuance: **PASS**
3. Three services (`database-pool`, `payment-service`, `order-service`) + dependency DAG: **PASS**
4. ShopFlow telemetry shipper configured (`/telemetry/configure` + `/telemetry/push-now`) + 25 healthy baseline points: **PASS**
5. Injected `payment_timeout` on ShopFlow (`POST /payments/charge` → `504`, `GET /components/payment-service/health` → `503`): **PASS**
6. Telemetry ingestion verified (`30` stored samples on `payment-service`): **PASS**
7. Anomaly detection triggered (`ISOLATION_FOREST_ML`, `modelVersion=ml-v1.0.0`, `anomalyScore=5`, `fallbackUsed=false`): **PASS**
8. Alertmanager v4 webhook ingested & deduplicated idempotently (`1` alert record from 2 identical deliveries): **PASS**
9. Automatic `OPEN` incident created: **PASS**
10. Historical incident retrieval returned earlier resolved `payment_timeout` match (`matchedCount=1`): **PASS**
11. Root-cause candidate ranking returned `payment-service` (`score=0.95`) backed by anomaly, 12 real error logs, and 3 firing alerts with explicit correlational caveat: **PASS**
12. Two concurrent STOMP WebSocket sessions joined (`participantsCount=2`), live chat delivered cross-session in `254.37ms`: **PASS**
13–14. Engineer requested `RESTART_DEMO_SERVICE`, Owner approved (`Engineer` self-approval rejected `403`), ShopFlow recovered (`beforeHealthy=false` → `afterHealthy=true`, HTTP `200`, `COMPLETED`): **PASS**
15. Incident resolved (`RESOLVED`): **PASS**
16–18. Generated `PAYMENT_TIMEOUT` scenario → approved → executed in staging → verified `PASSED` (`failureReproduced=true`, `recoveryVerified=true`, `cleanupVerified=true`, promoted to `VERIFIED`): **PASS**
19–23. Registered repo + delivered signed GitHub `pull_request` webhook (`X-Hub-Signature-256`) → matched `2` historical incidents, flagged `PAYMENT_WORKFLOW` & `CONNECTION_POOL` changes, executed staging experiment (`PASSED`), and emitted evidence-backed `WARNING` (`riskScore=67.2`, `mlRiskScore=58.99`): **PASS**

---

## 3. Security Verification Results

| Check | Expected | Observed |
| --- | --- | --- |
| Cross-organization analytics filter (`organizationId=tenantB`) | `403 Forbidden` | `403` |
| Cross-tenant incident read | `404 Not Found` | `404` |
| Tampered / invalid Bearer JWT | `401 Unauthorized` | `401` |
| Invalid `X-LiveOps-Key` telemetry ingestion | `401 Unauthorized` | `401` |
| Invalid GitHub HMAC `X-Hub-Signature-256` | `403 Forbidden` | `403` |
| `ENGINEER` attempting to approve high-risk remediation | `403 Forbidden` | `403` |
| Creating regression scenario targeting `PRODUCTION` | `400 Bad Request` | `400` |
| Cross-tenant STOMP `/topic/tenants/*` subscription | Blocked | Verified (`StompJwtChannelInterceptorTest`) |
| Invalid metric unit (`req/s`) | `400 Bad Request` | `400` (`Unsupported metric unit`) |

---

## 4. Measured Performance Benchmarks

Measured directly on the local Windows host (`3.91 GB` RAM, single-node H2 PG-mode + Uvicorn single workers, local loopback HTTP):

| Workload | Sample Size | Measured Result |
| --- | --- | --- |
| **Telemetry Batch Ingestion** (`50` items/batch) | `500` metrics (`10` batches) | **`598.4 metrics/sec`** (`0.835s`), avg `78.14ms`, **p50 `65.65ms`**, **p95 `191.73ms`** |
| **Alertmanager Webhook & Auto-Incident** | `15` sequential calls | avg `147.98ms`, **p50 `142.59ms`**, **p95 `269.93ms`** |
| **Filtered Reliability Analytics Query** (`GET /api/v1/analytics/reliability`) | `15` calls | avg `129.76ms`, **p50 `80.14ms`**, **p95 `574.61ms`** |
| **Python ML `IsolationForest` Direct Inference** (`/ml/v1/anomaly/detect`) | `15` calls | avg `228.06ms`, **p50 `197.14ms`**, **p95 `456.04ms`** |
| **WebSocket STOMP 5-Client Concurrent Broadcast** | `5` active connections | **`79.81ms`** end-to-end delivery to all 5 clients |
| **Transactional Outbox Relay Lag** (`createdAt` → `publishedAt`) | `22` events | avg `1489.91ms`, **p50 `1373ms`**, **p95 `3015ms`** (bounded by 3s scheduler interval) |

> **Caveat:** Local H2 benchmarks reflect single-developer laptop conditions rather than multi-node AWS RDS/ElastiCache/MSK throughput under sustained multi-tenant load. Use `loadtest/k6-webhook-burst.js` against the Docker Compose / Postgres stack to profile staging targets.
