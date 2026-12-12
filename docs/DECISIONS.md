# LiveOps — Architecture Decision Records (DECISIONS.md)

## ADR-001: Modular Monolith in Spring Boot Before Microservices
* **Decision:** Keep all 16 core backend domains inside a single Spring Boot modular monolith (`com.liveops.modules.*`), extracting only `ml-service` (Python ML ecosystem) and `shopflow` (external demo target) as separate processes.
* **Rationale:** Eliminates distributed transaction/network overhead across incident, alert, SLA, and deployment modules on a single developer's 3.91 GB RAM machine while enforcing clean module boundaries.

## ADR-002: Lightweight Local Mode Alongside Docker/PostgreSQL Parity
* **Decision:** Support an H2 (`MODE=PostgreSQL`) + in-process Outbox + in-memory presence/rate-limit local mode (`dev` profile) alongside PostgreSQL 16 + Redis + Kafka (`postgres` profile / Docker Compose).
* **Rationale:** Machine inspection showed `3.91 GB` total RAM, `2.32 GB` free on `C:`, and no Docker Desktop installed. Keeping Flyway SQL portable across both H2 PG-mode and PostgreSQL 16 allows full local development and testing without sacrificing production architecture or CI Testcontainers coverage.

## ADR-003: Transactional Outbox for Event Reliability
* **Decision:** Persist domain events to `outbox_events` inside the same JPA transaction as incident mutations, then relay asynchronously to Kafka (`liveops.incidents`, etc.) with exponential-backoff retries.
* **Rationale:** Guarantees zero silent event loss if Kafka is unavailable when a transaction commits.

## ADR-004: Python FastAPI for ML Service & ShopFlow Simulator
* **Decision:** Run ML inference/training (`ml-service/`) and the ShopFlow demo (`shopflow/`) in Python FastAPI (`:8090`, `:8095`) rather than embedding ML in Java or running a second heavy JVM for ShopFlow.
* **Rationale:** Python `scikit-learn`/`pandas`/`joblib` are native for ML, and FastAPI consumes ~60–90 MB RAM per service compared to ~300+ MB per additional JVM.

## ADR-005: Deterministic Policy + Staging Experiments as Release Source of Truth
* **Decision:** Release decisions (`PASS` / `WARN` / `BLOCK`) are computed deterministically from verified staging experiment outcomes, historical matches, and organization `DeploymentPolicy` thresholds—never from an unconstrained LLM opinion.
* **Rationale:** Ensures repeatable, auditable, and safe CI/CD release gates.

## ADR-006: Preserving `1.PNG` Dark Bento Visual Language
* **Decision:** Retain the dark obsidian (`#121216`) + charcoal (`#1f2026`) + pink (`#ec2770`) + blue (`#1b73f3`) bento dashboard style on `#/overview` while using task-adapted layouts (tables, split incident rooms, filtered analytics charts, paginated audit trails) on operational sub-routes.

## ADR-007: Hash-Synchronized 22-View Shell & Dependency-Light SVG Charts
* **Decision:** Synchronize the grouped 22-page workspace navigation via `#/...` URL hash routing and build interactive SVG charts cleanly inside React/TypeScript without heavy third-party charting/router packages.
* **Rationale:** Keeps the production JS bundle compact (`442 kB` gzipped `113.6 kB`) and deterministic in offline builds while preserving browser navigation history and direct API-backed visualization across every chart.

## ADR-008: Dedicated Python Dockerfiles & Matrix CI Pipeline
* **Decision:** Provide dedicated slim Python 3.12 Dockerfiles for `ml-service/` and `shopflow/`, healthchecks and shared-secret wiring in `docker-compose.yml`, `.env.example`, and CI jobs testing Java, React/TypeScript (`npm test`), and both Python services on every push.
* **Rationale:** Ensures parity between local lightweight runs and multi-container deployments on Docker/AWS.
