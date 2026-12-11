# LiveOps — AI-Assisted, Closed-Loop Incident Response & Failure-Aware Deployment Intelligence

LiveOps connects production observability and real-time incident response directly to automated regression verification and failure-aware release decisions.

## Repository Structure
- `backend/` — Java 21 + Spring Boot modular monolith (REST, JWT/RBAC, STOMP WebSockets, Flyway, Transactional Outbox, Kafka, Redis, Prometheus)
- `frontend/` — React + TypeScript + Vite operations console
- `ml-service/` — Python 3.12 + FastAPI + scikit-learn inference & training service *(skeleton ready; Phase 4)*
- `shopflow/` — Standalone FastAPI e-commerce failure-injection simulator *(skeleton ready; Phase 6)*
- `infrastructure/` — Local low-RAM scripts, AWS topology docs, plus root `docker-compose.yml`
- `docs/` — Complete system documentation:
  - [ARCHITECTURE.md](docs/ARCHITECTURE.md)
  - [DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md)
  - [API_DOCUMENTATION.md](docs/API_DOCUMENTATION.md)
  - [ML_DESIGN.md](docs/ML_DESIGN.md)
  - [SECURITY.md](docs/SECURITY.md)
  - [DECISIONS.md](docs/DECISIONS.md)
  - [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)

## Quick Start (Lightweight Local Mode — No Docker Required)

Designed for machines with ~4 GB RAM (`3.91 GB` total RAM):

### 1. Backend (`http://localhost:8080`)
```powershell
cd D:\liveops\backend
$env:JAVA_TOOL_OPTIONS="-Xms128m -Xmx512m"
.\mvnw.cmd spring-boot:run -o
```

### 2. Frontend (`http://127.0.0.1:5173`)
```powershell
cd D:\liveops\frontend
npm install
npm run dev -- --host 127.0.0.1
```

Or launch both via `.\infrastructure\scripts\start-local.ps1`.

### Full Containerized Mode (8+ GB RAM / Docker Hosts & CI)
```bash
docker compose --profile observability up --build
```
