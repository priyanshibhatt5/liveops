# LiveOps — External Application & ShopFlow Integration Guide

Follow this guide to connect any production microservice or the standalone **ShopFlow** demo application to LiveOps using strictly public HTTP APIs and scoped credentials.

---

## 1. Prerequisites & Credentials Setup

1. **Register or log in** (`POST /api/v1/auth/register` or `/api/v1/auth/login`) and obtain a JWT bearer token.
2. **Register an Application** in the **Apps** tab (`POST /api/v1/applications`):
   ```bash
   curl -X POST http://localhost:8080/api/v1/applications \
     -H "Authorization: Bearer <JWT>" \
     -H "Content-Type: application/json" \
     -d '{"name":"ShopFlow","environment":"staging","repoUrl":"https://github.com/org/shopflow"}'
   ```
3. **Issue an Ingestion API Key** (`POST /api/v1/applications/{appId}/api-keys`):
   ```bash
   curl -X POST http://localhost:8080/api/v1/applications/<APP_ID>/api-keys \
     -H "Authorization: Bearer <JWT>" \
     -H "Content-Type: application/json" \
     -d '{"name":"shopflow-agent"}'
   ```
   Copy `rawKey` (`lo_live_...`) immediately — LiveOps stores only its SHA-256 hash and displays the secret once.

4. **Register Monitored Services** (`POST /api/services`), linking `applicationId` and optionally configuring `tier`, `runtime`, `versionTag`, and `prometheusScrapeUrl`:
   ```bash
   curl -X POST http://localhost:8080/api/services \
     -H "Authorization: Bearer <JWT>" \
     -H "Content-Type: application/json" \
     -d '{
       "name": "payment-service",
       "applicationId": "<APP_ID>",
       "healthUrl": "http://127.0.0.1:8095/components/payment-service/health",
       "checkIntervalSeconds": 30,
       "failureThreshold": 2,
       "tier": "CRITICAL_PATH",
       "runtime": "python-fastapi",
       "versionTag": "v1-stable",
       "prometheusScrapeUrl": "http://127.0.0.1:8095/metrics"
     }'
   ```

---

## 2. Connecting Telemetry & Alerts

### Option A — REST Telemetry & Structured Logs (`X-LiveOps-Key`)
- **Single / Batch Metrics:** `POST /api/v1/telemetry/metrics` or `POST /api/v1/telemetry/metrics/batch`
- **Single / Batch Logs:** `POST /api/v1/telemetry/logs` or `POST /api/v1/telemetry/logs/batch`
- **Authenticated Alerts:** `POST /api/v1/telemetry/alerts` (supports optional `Idempotency-Key` header)

### Option B — OpenTelemetry OTLP-JSON Export
Configure your OTLP HTTP JSON exporter (or collector) to target:
- `POST http://localhost:8080/api/v1/telemetry/otel/metrics` with `X-LiveOps-Key: <RAW_KEY>`
- `POST http://localhost:8080/api/v1/telemetry/otel/logs` with `X-LiveOps-Key: <RAW_KEY>`

Include `liveops.service_id`, `liveops.service_key`, or `service.name` in `resource.attributes` (or pass `?serviceId=<UUID>`).

### Option C — Prometheus Integration (Push or Pull Scrape)
- **Active Pull Scrape:** Set `prometheusScrapeUrl` on the service and call `POST /api/services/{serviceId}/scrape-prometheus` (or click **Scrape /metrics** in **Services → Service Details**).
- **Direct Exposition Push:** `POST /api/v1/telemetry/prometheus/{serviceId}` (`Content-Type: text/plain`) with `X-LiveOps-Key`.

### Option D — Prometheus Alertmanager Webhook v4
Point Alertmanager receivers at LiveOps with an application API key (`lo_live_...`) passed either via `X-LiveOps-Key` or Alertmanager's built-in `http_config.authorization` Bearer header:
```yaml
receivers:
  - name: liveops-critical
    webhook_configs:
      - url: 'http://localhost:8080/api/v1/webhooks/alertmanager/<SERVICE_KEY>'
        send_resolved: true
        http_config:
          authorization:
            type: Bearer
            credentials: '<RAW_X_LIVEOPS_KEY>'
```
*(Custom callers may also authenticate with `-H "X-LiveOps-Key: <RAW_X_LIVEOPS_KEY>"` on `/api/v1/webhooks/alertmanager/<SERVICE_KEY>` or `/api/v1/webhooks/alertmanager`.)*
LiveOps rejects unauthenticated/invalid keys with `401`, cross-tenant/cross-app keys with `403`, deduplicates retries via `(tenant_id, idempotency_key)`, and closes matching active incidents when `status: "resolved"` arrives.

---

## 3. Running & Wiring the ShopFlow Demo App (`shopflow/`)

1. Start ShopFlow in its own lightweight process (port `8095`):
   ```powershell
   cd D:\liveops\shopflow
   python -m uvicorn app.main:app --host 127.0.0.1 --port 8095
   ```
2. Configure ShopFlow via HTTP (`POST http://127.0.0.1:8095/telemetry/configure`) with your LiveOps URL, `X-LiveOps-Key`, and service ID/key map for `order-service`, `payment-service`, `inventory-service`, `database`, and `background-worker`.
3. Generate orders (`POST /orders`), push telemetry (`POST /telemetry/push-now`), inspect charts in LiveOps **Telemetry**, inject controlled faults (`POST /faults/inject`), observe incidents open automatically, and revert cleanly (`POST /faults/reset`).
