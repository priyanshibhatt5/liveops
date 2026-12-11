# ShopFlow Sample E-Commerce System (`shopflow/`)

Standalone Python FastAPI e-commerce demonstration system monitored by LiveOps strictly via public HTTP telemetry, logs, health probes, Prometheus `/metrics`, and Alertmanager v4 webhooks. Never accesses the LiveOps database directly.

## Simulated Components
- **Order Service** (`POST /orders`, `GET /orders`, `/components/order-service/health`)
- **Payment Service** (`POST /payments/charge`, `/components/payment-service/health`)
- **Inventory Service** (`GET /inventory`, `/components/inventory-service/health`)
- **Simulated DB Pool** (`/components/database/health`) — configurable `maxConnections=20` & exhaustion tracking
- **Background Worker** (`/components/background-worker/health`) — async fulfillment queue depth & drain simulation

## Controlled, Reversible Failure Injections (`/faults/inject`, `/faults/reset`)
Guarded by `SHOPFLOW_ALLOW_FAULT_INJECTION=true` (returns `403` if disabled):
- `latency_ms` — artificial response delay (`0`–`10000` ms)
- `http_500_rate` — simulated 5xx error burst (`0.0`–`1.0`)
- `payment_timeout` — upstream payment gateway timeout (`504`)
- `db_pool_exhaustion` — saturates DB connections (`503`)
- `service_unavailable` — marks `/health` and `/orders` `503`
- `queue_backlog` — stalls worker drain and builds queue backlog
- `retry_storm` / `release_version: "v2-bad-retry"` — multiplies gateway retries x5 and saturates DB pool

## Local Run & Tests
```powershell
cd D:\liveops\shopflow
python -m unittest discover -s tests -v
python -m uvicorn app.main:app --host 127.0.0.1 --port 8095
```
