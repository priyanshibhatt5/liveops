# ShopFlow Sample E-Commerce System (`shopflow/`)

Standalone Python FastAPI e-commerce demonstration system monitored by LiveOps via real HTTP telemetry, logs, health probes, and Alertmanager-style webhooks. Never accesses the LiveOps database directly.

## Simulated Components
- **Order Service** (`POST /orders`, `GET /orders`)
- **Payment Service** (gateway call + configurable retry policy + timeout simulation)
- **Inventory Service** (stock reservation + latency injection)
- **Simulated DB Pool** (configurable `max_connections` & exhaustion scenario)
- **Background Queue Worker** (backlog injection & drain rate)

## Controlled Failure Injections
- `latency` — artificial response delay
- `http_500` — error burst on endpoints
- `gateway_timeout` — upstream payment timeout
- `db_pool_exhaustion` — retry storm saturating DB connections
- `queue_backlog` — worker backlog buildup
- `deployment_regression` — `v2-bad-retry` vs `v3-fixed-retry` release toggle
