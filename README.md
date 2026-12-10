# LiveOps — Real-Time Incident Management & Operations Platform

A multi-tenant, event-driven incident detection, escalation, and real-time operations platform built with **Java 21**, **Spring Boot**, **Apache Kafka**, **Redis**, **PostgreSQL**, **WebSockets (STOMP)**, and **React + TypeScript**.

## Key Implemented Engineering Features

1. **Multi-Tenant Security & RBAC (`Spring Security`, `JWT`, `STOMP ChannelInterceptor`)**
   - Organization (`Tenant`) isolation across REST APIs, database queries, and STOMP WebSocket subscriptions.
   - `ADMIN`, `RESPONDER`, and `VIEWER` roles enforced on mutations.
2. **Java 21 Virtual-Thread Health Prober & Webhook Ingestion**
   - Periodic non-blocking HTTP probes using `Executors.newVirtualThreadPerTaskExecutor()` with SSRF protection.
   - Inbound webhook alert ingestion (`POST /api/webhooks/alerts/{serviceKey}`) with fingerprint-based alert deduplication.
3. **Transactional Outbox & Apache Kafka Pipeline**
   - Incident lifecycle & escalation events are written atomically to `outbox_events` in the same database transaction, then relayed with exponential-backoff retries to Apache Kafka (`liveops.incidents`).
   - Runs cleanly with an in-process Spring event publisher in `dev` mode (no Docker required) and switches to `KafkaTemplate` + `@KafkaListener` when `LIVEOPS_KAFKA_ENABLED=true` (verified via `@EmbeddedKafka`).
4. **SLA & Auto-Escalation Engine**
   - Configurable acknowledgement timeouts, resolution SLAs, escalation targets, and outbound webhook alerts.
   - Background evaluator marks overdue incidents as `ESCALATED` / `SLA_BREACHED`, emits timeline + outbox events, and records notification audit logs.
5. **Service Dependency Mapping & Blast Radius**
   - Directed acyclic dependency graph (`service_dependencies`) with cycle detection and BFS downstream impact calculation.
6. **Analytics, Responder Presence & Prometheus Observability**
   - Real-time **MTTA**, **MTTR**, **SLA Compliance %**, **Uptime %**, deduplication savings, and outbox delivery stats (`/api/analytics`).
   - Responder presence heartbeat backed by Redis (`LIVEOPS_REDIS_ENABLED=true`) or in-memory TTL fallback.
   - Micrometer metrics exposed at `/actuator/prometheus` (`liveops.incidents.created`, `liveops.alerts.deduplicated`, `liveops.outbox.published`, `liveops.sla.breaches`, `liveops.healthcheck.latency`).

---

## Quick Start (Zero-Docker Local Dev)

### 1. Backend (`http://localhost:8080`)
```powershell
cd D:\liveops\backend
.\mvnw.cmd spring-boot:run
```

### 2. Frontend (`http://localhost:5173`)
```powershell
cd D:\liveops\frontend
npm install
npm run dev
```

### Full Stack With Docker Compose (PostgreSQL 16 + Redis + Kafka + Prometheus + Grafana)
```bash
docker compose --profile observability up --build
```

### Load Testing (`k6`)
```bash
k6 run -e SERVICE_KEY=svc_your_key loadtest/k6-webhook-burst.js
```
