# Lightweight Local Development Mode (No Docker Required)

Designed specifically for resource-constrained machines (~4 GB RAM, limited C: disk space).

## Resource Budget
- **Spring Boot Backend (`:8080`)**: `JAVA_TOOL_OPTIONS="-Xms128m -Xmx512m"` using embedded H2 (`MODE=PostgreSQL`) + Flyway migrations + in-process `LocalOutboxPublisher` + `InMemoryPresenceService`.
- **Vite React Frontend (`:5173`)**: ~120 MB RAM.
- **ML Service (`:8090`, Phase 4)**: ~90 MB RAM (`uvicorn` single worker).
- **ShopFlow Demo (`:8095`, Phase 6)**: ~60 MB RAM (`uvicorn` single worker).

Total footprint: **< 900 MB RAM**, keeping Windows responsive without WSL2/Docker Desktop overhead.
