# LiveOps — Architecture, AI/ML & Technology Trade-Off Deep Dive

**Baseline Commit:** `3419841`  
**Companion Docs:** [DEVELOPER_HANDOVER.md](DEVELOPER_HANDOVER.md) · [DEMO_RUNBOOK.md](DEMO_RUNBOOK.md) · [INTERVIEW_PREPARATION.md](INTERVIEW_PREPARATION.md)

---

## 1. System Architecture & Runtime Topologies

LiveOps balances **enterprise distributed-systems design** (PostgreSQL, Redis, Kafka, Prometheus/Grafana, separate FastAPI ML inference, standalone ShopFlow simulator) with **practical single-machine ergonomics** (running cleanly under ~900 MB RAM on a 3.91 GB Windows machine without Docker).

```mermaid
flowchart TB
    subgraph Clients["External Producers & Browser"]
        FE["React 18 + Vite UI (:5173)<br/>Hash Router (22 Views), SVG Charts, STOMP Client"]
        SF["ShopFlow Simulator (:8095)<br/>5 Components, Prom Metrics, 7 Fault Profiles"]
        GH["GitHub / Prometheus Alertmanager"]
    end

    subgraph Backend["LiveOps Backend (:8080) — Java 21 Modular Monolith"]
        FILTERS["CorrelationIdFilter -> RateLimitFilter -> JwtFilter -> ApiKeyFilter"]
        MODULES["16 Domain Modules<br/>Identity, Orgs, Apps, Services, Telemetry, Anomaly, Alerts,<br/>Incidents, Collaboration, Intelligence, Remediation,<br/>Experiments, Deployments, Analytics, Outbox, Audit"]
        OUTBOX["Transactional Outbox + Scheduler"]
        WS["Spring STOMP Broker (/ws)"]
    end

    subgraph InfraLocal["Mode A: Local Lightweight Profile (Default)"]
        H2[("H2 JDBC MODE=PostgreSQL")]
        MEM["InMemory RateLimiter / Presence / LocalOutboxPublisher"]
    end

    subgraph InfraProd["Mode B: Docker Compose / AWS Profile (postgres / prod)"]
        PG[("PostgreSQL 16 + Flyway V1-V13")]
        RDS[("Redis 7<br/>Presence, Dedup, Rate Limit, WS PubSub")]
        KFK[["Apache Kafka 3.8<br/>liveops.incidents & .dlq"]]
    end

    ML["Python FastAPI ML Engine (:8090)<br/>Hybrid IsoForest+OC-SVM, TF-IDF, LogisticReg"]

    FE <-->|"REST JSON + STOMP /ws"| FILTERS
    SF -->|"HTTP + X-LiveOps-Key"| FILTERS
    GH -->|"HMAC-SHA256 / Bearer / X-LiveOps-Key"| FILTERS
    FILTERS --> MODULES
    MODULES --> OUTBOX
    MODULES <-->|"/ml/v1/* + X-LiveOps-ML-Secret"| ML
    MODULES -. "Local Dev" .-> H2
    OUTBOX -. "Local Dev" .-> MEM
    MODULES -. "postgres/prod" .-> PG
    MODULES -. "postgres/prod" .-> RDS
    OUTBOX -. "postgres/prod" .-> KFK
    WS --> FE
```

### 1.1 Component Responsibilities

| Component | Port | Tech Stack | Role in Platform |
|---|---|---|---|
| **Frontend Console (`frontend/`)** | `5173` (Nginx `80` in Docker) | React 18, TypeScript, Vite, Lucide Icons, `@stomp/stompjs` | 22-route reliability UI, live STOMP war rooms, API key management, real analytics/metric SVG charts, interactive approval & release gate workflows |
| **Spring Boot Core (`backend/`)** | `8080` | Java 21 (Virtual Threads), Spring Boot 4.2, Security, JPA, Flyway | System of record, auth/RBAC, multi-tenancy, outbox/Kafka relay, ML client fallback, safe remediation & experiment runners, deployment risk engine |
| **ML Intelligence (`ml-service/`)** | `8090` | Python 3.12, FastAPI, `scikit-learn==1.9.1`, `numpy`, `scipy`, `joblib` | Stateless scoring & training service (`/ml/v1/*`): anomaly detection, incident fingerprinting, similarity retrieval/clustering, RCA ranking, recurrence prediction, release scoring |
| **ShopFlow Demo (`shopflow/`)** | `8095` | Python 3.12, FastAPI, `httpx`, `prometheus-client` | Standalone 5-service ecommerce simulator emitting real telemetry & Alertmanager webhooks over HTTP; never accesses LiveOps's DB directly |
| **Infrastructure (`docker-compose.yml`)** | `5432`/`6379`/`9092` | PostgreSQL 16, Redis 7, Kafka 3.8, Prometheus, Grafana | Production parity datastore, cross-node presence/rate-limit/STOMP PubSub, durable event streaming, metrics dashboards |

### 1.2 Local vs. Docker/Production Infrastructure Switching

Spring Boot interfaces isolate business logic from backing infrastructure cleanly via `@ConditionalOnProperty`:
- **Outbox Relay (`OutboxPublisher`):** `LocalOutboxPublisher` (local default) vs. `KafkaOutboxPublisher` (`liveops.kafka-enabled=true`).
- **Rate Limiting (`RateLimiter`):** `InMemoryRateLimiter` vs. `RedisRateLimiter` (`liveops.redis-enabled=true`).
- **Short-Lived State & Presence (`ShortLivedStateStore`, `IncidentRoomPresenceStore`, `RealtimeBroadcaster`):** In-memory concurrent maps vs. Redis keys/PubSub (`RedisStompBroadcaster` subscribing on Redis channel to relay STOMP messages across horizontally scaled backend instances).
- **Production Safety Profiles (`application-postgres.yml`, `application-prod.yml`):** Disable `/h2-console`, set `allow-private-health-urls=false`, remove unsafe default secrets, and activate `ProductionSecurityValidator` fail-fast boot checks.

---

## 2. AI / ML Architecture Deep Dive (`ml-service/`)

### 2.1 Why FastAPI Is Separate from Spring Boot
1. **Ecosystem Fit:** `scikit-learn` (`IsolationForest`, `OneClassSVM`, `TfidfVectorizer`, `AgglomerativeClustering`, `LogisticRegression`) runs natively in Python without brittle JNI bridges or heavy ONNX conversion pipelines.
2. **Isolation & Memory Control:** Keeping ML stateless (`zero` direct database credentials; Java fetches tenant-scoped records and passes typed DTOs over HTTP) guarantees Python cannot leak cross-tenant DB rows and consumes only ~90 MB RAM lazily via `LazyModelBundle`.
3. **Graceful Degradation:** Java's `MlClientService` applies connect (`1s`) and read (`6s`) timeouts plus a circuit breaker (`3` consecutive failures -> open for `30s`). If Python stops or restarts, `BaselineAnomalyService` and `IncidentIntelligenceService` immediately fall back to Java Z-score detection and deterministic evidence scoring without dropping alerts or requests.

### 2.2 Models, Preprocessing & Why `ml-v1.1.0` Uses Hybrid Anomaly Detection

| Capability | Endpoint | Model / Algorithm | Features & Behavior | Insufficient Data Guard |
|---|---|---|---|---|
| **Anomaly Detection** | `POST /ml/v1/anomaly/detect` | **`Hybrid IsolationForest + OneClassSVM(rbf)`** (`ml-v1.1.0`) + time-series Z-score | 5 metrics: `order_latency_ms`, `payment_latency_ms`, `error_rate_pct`, `db_pool_usage_pct`, `worker_queue_depth`. Healthy baselines scaled by `StandardScaler` with minimum scale floor. Combined anomaly threshold (`score >= 2.2` and `(iso == -1 or -oc_dec >= 1.1)`) OR series `\|z\| >= 3.0`. | Returns `insufficientData=true` & `fallbackUsed=true` if `< 20` baseline points. |
| **Fingerprinting & Clustering** | `POST /ml/v1/fingerprint`, `/incidents/similar` | **SHA-256 normalized signature + `TfidfVectorizer` + `AgglomerativeClustering`** | Regex strips UUIDs, timestamps, IPs, and durations before tokenization so recurring errors cluster cleanly even across shifting pod IDs/latencies (`metric="cosine"`, `distance_threshold=0.65`). | Empty candidates returns empty matches cleanly. |
| **Root-Cause Ranking** | `POST /ml/v1/incidents/root-cause` | **Multi-Signal Weighted Evidence Ranker** | Combines service target (`+0.12`), upstream topology dependency (`+0.18`), multivariate anomalies (`+0.08..0.35`, extra `+0.10` if upstream), error logs, firing alerts, commits, and similar incidents. Explicitly emits correlation-is-not-causation caveat and separates `evidence` from `hypotheses`. | Returns `insufficientData=true, uncertainty=1.0` when all signals empty. |
| **Recurrence Prediction** | `POST /ml/v1/incidents/recurrence-risk` | **StandardScaler + `LogisticRegression`** | 7 features (`past_incident_count_30d`, `resolved_ratio_30d`, `mean_time_to_resolve_min`, `sla_breached_count`, `reopened_count`, `recent_config_changes`, `anomaly_count_24h`). Emits probability + `90%` approximate confidence interval. | Below `5` total or `2` resolved histories -> withholds ML probability (`recurrenceProbability=None`, `insufficientData=true`) and falls back to transparent `RULE_BASED_HEURISTIC`. |
| **Remediation Ranking** | `POST /ml/v1/remediation/rank` | **Runbook TF-IDF Cosine + Verified Historical Outcomes** | Never invents historical success rates when past execution records are absent (`insufficientHistory=true`). | Deterministic allowlist suggestion with explicit history disclaimer. |
| **Release Risk Scoring** | `POST /ml/v1/deployments/risk-score` | **Hybrid Similarity + Risky Path Heuristics** | Advisory signal only (`0.18` weight in Java `calculatePolicyDecision`); never acts as sole blocker. | Uses policy/test failures cleanly. |

**Key Lesson Solved (`ml-v1.0.0 -> ml-v1.1.0`):** In `ml-v1.0.0`, pure `IsolationForest` achieved only **`0.0417` (`1/24`) recall on `queue_backlog` faults** because healthy ShopFlow episodes had zero variance in `worker_queue_depth` (`0`), `error_rate_pct` (`0`), and `db_pool_usage_pct` (`10`). Tree splits barely cut zero-variance healthy dimensions. Adding `OneClassSVM(kernel="rbf", nu=0.02)` over scale-floored healthy features raised held-out synthetic **`queue_backlog` recall to `1.0000` (`24/24`)**, while preserving noise tolerance (`q <= 4` minor bursts ignored; `q >= 6` flagged) (`F1 = 0.9917`, `FPR = 0.0064`).

### 2.3 Data Leakage Prevention & Honest Synthetic Benchmark Caveats

- **Zero Episode Leakage:** `ml-service/app/training/train.py` uses **`GroupShuffleSplit` keyed by `episode_id`** across `60` ShopFlow episodes (`1,440` samples -> `42` train episodes / `18` test episodes), and fits `StandardScaler`, `IsolationForest`, and `OneClassSVM` strictly on **healthy rows (`y == 0`) inside the training split only**. Verified programmatically by `test_episode_group_split_prevents_leakage`.
- **Reproducibility & ABI Stability:** Seeded (`seed=42`), evaluates and persists `eval_report.json` (`ml-v1.1.0`, `sklearnVersion=1.9.1`). On Ubuntu CI (`3.12`), an ABI mismatch (`1.9.1` pickle vs `1.10.0` wheel) was resolved in commit `6c5cf1d` by pinning versions in `requirements.txt` and adding automatic retrain recovery on `TypeError`/incompatible pickle load in `LazyModelBundle.ensure_loaded()`.
- **Important Interview Integrity Rule — Do NOT Exaggerate These Metrics:**
  - `F1 = 0.9917, ROC-AUC = 1.0` measures **synthetic held-out ShopFlow episodes**, where healthy telemetry stays inside a tight box and fault episodes inject abrupt step changes.
  - `1.0` TF-IDF Top-1/Top-3 similarity accuracy reflects `6` clean paraphrases built over `INCIDENT_TEXT_TEMPLATES`.
  - `0.9641` recurrence ROC-AUC reflects a `LogisticRegression` classifier recovering a synthetic linear risk label rule (`+ gauss(0, 0.08)`).
  - Real-world production telemetry has noisier baselines, gradual drift, and diverse failure modes; LiveOps marks `syntheticShopFlowEvaluation: true` in `eval_report.json` so synthetic benchmarks are never misrepresented as production SLA guarantees.

---

## 6. Technology Interview Preparation Matrix

| Technology | Why Chosen | Exact Problem Solved in LiveOps | Viable Alternative | Architectural Trade-Off Made |
|---|---|---|---|---|
| **Java 21 & Spring Boot 4.2** | Strong typing, mature Security/JPA ecosystem, **Virtual Threads** (`spring.threads.virtual.enabled=true`) | Handles blocking HTTP health probes, DB transactions, Kafka publishing, and WebSocket sessions cleanly with low thread overhead | Go / Node.js / Quarkus | Slightly higher baseline RAM (~250 MB vs Go ~40 MB) accepted for rapid, structured enterprise backend modules & Spring Security/Flyway maturity |
| **Modular Monolith vs Microservices** | Fastest cohesive reliability loop for a small engineering team / single developer | Keeps all 16 domains ACID-consistent in one deployable unit without cross-service Sagas or 8 separate JVMs | 16 Spring Cloud microservices | Trades independent service scaling for clean transaction boundaries, ~512 MB local heap budget, and zero distributed network hops |
| **PostgreSQL 16 + Flyway + H2 (`MODE=PostgreSQL`)** | ACID compliance, strict FK/unique indexes (`uq_alert_tenant_idempotency`), repeatable versioned schemas (`V1`–`V13`) | Stores multi-tenant operational state, audit logs, outbox events & historical scenarios; H2 PG-mode enables offline Windows dev | MongoDB / MySQL | Enforces schema discipline & prevents H2 drift via `PostgresTestcontainersTest` in CI against `postgres:16-alpine` |
| **Shared-Schema Multi-Tenancy (`tenant_id`)** | Cost-efficient SaaS isolation with single connection pool & single migration pipeline | Isolates every tenant query at service/repository boundary (`findByIdAndTenantId`) without provisioning per-customer DBs | Database-per-tenant or Schema-per-tenant | Lower ops/RAM cost, at the trade-off of strict developer discipline to never write unscoped queries (audited & regression tested) |
| **Transactional Outbox + Apache Kafka** | Eliminates the dual-write anomaly between DB commit and message publish | Incident creations/transitions atomically commit to `incidents` + `outbox_events` and relay reliably to `liveops.incidents` + `.dlq` | Direct `KafkaTemplate.send()` inside HTTP handler / RabbitMQ | Adds outbox table + scheduler complexity to guarantee at-least-once delivery without 2PC (`XA`) distributed transactions |
| **Redis (Conditional Abstraction)** | Sub-millisecond TTL state, cross-pod Pub/Sub, sliding rate-limit counters | Backs STOMP multi-pod broadcast (`RedisStompBroadcaster`), room presence TTLs, Kafka consumer dedup, and HTTP rate limiting | Hazelcast / Database polling | Abstracted behind `ShortLivedStateStore` & `RateLimiter` interfaces so local `InMemory*` swaps seamlessly with `Redis*` in Compose |
| **WebSocket + STOMP** | Bidirectional sub-second war-room chat, notes concurrency updates, and live presence | Replaces noisy 1s HTTP polling in live incident collaboration (`IncidentRoomController`), while using delta `?after=` sync on reconnect | Server-Sent Events (SSE) + REST POST | More stateful than SSE (`StompJwtChannelInterceptor` needed), but natively handles client-to-server `SEND`, heartbeats, and room topics |
| **Python FastAPI + scikit-learn** | Lightweight, native ML model serving without embedding Python inside JVM | Serves anomaly detection (`Hybrid IsolationForest + OneClassSVM`), clustering, and recurrence risk under ~90 MB RAM | ONNX Runtime in Java / LLM API calls | Adds one HTTP hop (mitigated with timeouts + circuit breaker + Java Z-score fallback) to avoid coupling JVM stability to native ML C-extensions |
| **Deterministic Policy Gate over LLM Opinions** | Auditable, repeatable, safe CI/CD gating | Prevents release blocking on hallucinated text or unexecuted tests (`DeploymentIntelligenceService`) | Prompting GPT/Gemini to judge PRs | Less conversational flexibility, vastly higher engineering safety, explainability, and compliance for production release gates |
| **React 18 + TypeScript + Custom SVG Charts** | Static type safety across 22 routes + tiny production bundle (`442 kB` / `113.6 kB` gzip) | Real interactive telemetry charts (`MetricChart`, `OverviewBento`) and dashboards without heavyweight React charting wrappers | Next.js / Recharts / ECharts | Slightly more manual SVG code in `MetricChart.tsx`, rewarded with deterministic builds and fast rendering |
