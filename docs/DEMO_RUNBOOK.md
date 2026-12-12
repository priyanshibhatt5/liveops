# LiveOps — Lightweight Demonstration Runbook (Windows / ~4 GB RAM)

**Baseline Commit:** `3419841`  
**Target Environment:** Windows 10/11 (~3.91–4 GB RAM, no local Docker required). Keeps active runtime under ~900 MB RAM total.

---

## 1. Choose Your Demo Footprint

- **Tier 1 (Ultra-Light 2-Process Demo — UI, Incidents, Analytics, Simulation):** Runs only `backend` (`:8080`) + `frontend` (`:5173`). Uses Java Z-score anomaly fallback and UI webhook/commit simulation buttons.
- **Tier 2 (Full Closed-Loop Signature Demo — Telemetry, ML Anomaly, ShopFlow Faults, Remediation, Regression & Staging Gate):** Adds `ml-service` (`:8090`) and `shopflow` (`:8095`) on top of Tier 1. Keep Chrome open with at most 2 tabs and close heavy IDEs if free RAM < 700 MB.

---

## 2. Exact Startup Order & Commands

Open separate PowerShell terminals inside `D:\liveops`:

### Terminal 1 (Optional for Tier 2, Start First): Python ML Service (`:8090`)
```powershell
cd D:\liveops\ml-service
$env:LIVEOPS_ML_ENV = "local"
$env:LIVEOPS_ML_HOST = "127.0.0.1"
$env:LIVEOPS_ML_PORT = "8090"
python -m uvicorn app.main:app --host 127.0.0.1 --port 8090
```

### Terminal 2: Spring Boot Backend (`:8080`)
- Omit `LIVEOPS_ML_ENABLED=true` for Tier 1 (Z-score fallback), or set it for Tier 2:
```powershell
cd D:\liveops\backend
$env:JAVA_TOOL_OPTIONS = "-Xms128m -Xmx512m"
$env:LIVEOPS_ML_ENABLED = "true"
$env:LIVEOPS_ML_URL = "http://127.0.0.1:8090"
.\mvnw.cmd spring-boot:run -o
```
*(Wait until you see `Started LiveopsBackendApplication` in console logs.)*

### Terminal 3 (Optional for Tier 2): ShopFlow Simulator (`:8095`)
```powershell
cd D:\liveops\shopflow
$env:SHOPFLOW_ENV = "demo"
$env:SHOPFLOW_ALLOW_FAULT_INJECTION = "true"
$env:LIVEOPS_URL = "http://127.0.0.1:8080"
python -m uvicorn app.main:app --host 127.0.0.1 --port 8095
```

### Terminal 4: React + Vite Console (`:5173`)
```powershell
cd D:\liveops\frontend
npm run dev -- --host 127.0.0.1 --port 5173
```

---

## 3. Health Checks Before Starting the Demo

Verify each running component in PowerShell:
```powershell
Invoke-RestMethod http://127.0.0.1:8080/actuator/health    # Expect status: UP
Invoke-RestMethod http://127.0.0.1:8090/health             # Expect status: UP, modelVersion: ml-v1.1.0 (Tier 2)
Invoke-RestMethod http://127.0.0.1:8095/health             # Expect healthy: true (Tier 2)
```
Open **`http://127.0.0.1:5173`** in Chrome.

---

## 4. End-to-End Closed-Loop Demonstration Script (Signature Walkthrough)

### Step A — Register Organization, Invited Engineer & Application
1. Click **Register Organization** in the login screen:
   - Organization Name: `Acme SRE Demo`
   - Owner Email: `owner@acme.io`, Password: `Password123!`
2. Go to **Teams & Users** -> invite an `ENGINEER` (`eng@acme.io` / `Password123!`) so you can demonstrate dual-role remediation approval.
3. Go to **Apps & API Keys**:
   - Create Application: Name `ShopFlow`, Env `staging`.
   - Issue API Key (`shopflow-agent`) -> **copy `rawKey` (`lo_live_...`) immediately** (displayed once; SHA-256 hash stored).

### Step B — Register Services & Connect ShopFlow Telemetry
1. Go to **Services** -> register two services linked to `ShopFlow`:
   - `order-service`: Health URL `http://127.0.0.1:8095/components/order-service/health`, Prom URL `http://127.0.0.1:8095/metrics`
   - `payment-service`: Health URL `http://127.0.0.1:8095/components/payment-service/health`, Repo `acme/payments`, Webhook Secret `demo-gh-secret`
2. Go to **Service Topology** -> add dependency: `order-service` depends on `payment-service`.
3. Wire ShopFlow (`:8095`) with your `lo_live_...` key and copied `id` / `serviceKey` UUIDs (PowerShell):
   ```powershell
   $cfg = @{
     liveops_url = "http://127.0.0.1:8080"
     api_key = "<PASTE_LO_LIVE_KEY>"
     service_ids = @{ "order-service" = "<ORDER_SVC_ID>"; "payment-service" = "<PAYMENT_SVC_ID>" }
     service_keys = @{ "order-service" = "<ORDER_SVC_KEY>"; "payment-service" = "<PAYMENT_SVC_KEY>" }
   } | ConvertTo-Json
   Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8095/telemetry/configure -ContentType "application/json" -Body $cfg
   ```
4. Seed baseline telemetry (so ML reaches `>= 20` baseline points):
   ```powershell
   1..7 | ForEach-Object { Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:8095/telemetry/push-now?orders_to_simulate=5" | Out-Null }
   ```
   - **Expected:** Open **Telemetry & Health** (`payment-service`) to view baseline latency (~40ms) and zero anomalies.

### Step C — Inject Payment Timeout -> Auto-Detect Anomaly & Open Incident
1. Inject `payment_timeout` on ShopFlow and push telemetry:
   ```powershell
   Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8095/faults/inject -ContentType "application/json" -Body '{"payment_timeout":true}'
   Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:8095/telemetry/push-now?orders_to_simulate=3"
   ```
2. **Expected Outcomes:**
   - **Telemetry:** `payment-service` latency spikes (>1500ms) & error rate hits ~100%; **Anomaly Detection** records `HYBRID_ISO_OCSVM_ML` (`modelVersion: ml-v1.1.0`, or Z-score fallback if ML stopped).
   - **Alerts & Incidents:** ShopFlow dispatches an `X-LiveOps-Key`-authenticated Alertmanager v4 webhook (`ShopFlowPaymentGatewayTimeout`), creating/correlating a `CRITICAL` incident. Open **Incident List** -> click **Acknowledge** -> **Start Investigation**.

### Step D — Intelligence Centre & Live Incident Room
1. Open **Intelligence Centre** for the incident:
   - Inspect structured SHA-256 fingerprint, root-cause candidates (ranked via topology + anomaly + logs), and recurrence banner (`insufficientData=true` / heuristic triage on early history — never fabricated ML probabilities).
2. Open **Live Incident Room**:
   - Post a war-room chat message and edit **Shared Investigation Notes** (note optimistic locking `@Version` prevents silent overwrites across simultaneous responders).

### Step E — Engineer-Requested, Owner-Approved Safe Remediation
1. Open **Remediation & Runbooks**:
   - Demonstrate role separation (or log in with `eng@acme.io` in an incognito window to request `RESTART_DEMO_SERVICE` on `payment-service`, target `http://127.0.0.1:8095`). Notice it pauses as `PENDING_APPROVAL` — Engineer **cannot** self-approve (`403`).
2. Back in the `owner@acme.io` window, click **Approve & Execute**.
3. **Expected Outcome:** Before health check (`503`, `payment_timeout` active) -> allowlisted handler restart -> independent after-health verification -> **`Health Recovery: VERIFIED`** (`COMPLETED`). Go back to **Incident List** and click **Resolve**.

### Step F — Incident-to-Regression & Failure-Aware Release Gate
1. On the resolved incident, click **Generate Regression Scenario** (`PAYMENT_TIMEOUT`, `CANDIDATE` `v1`).
2. Review/click **Approve Scenario for Execution** -> enter staging base URL `http://127.0.0.1:8095` -> click **Execute Isolated Experiment**.
   - **Expected Outcome:** Baseline probe (`200`) -> injects `payment_timeout` -> measures `during` errors -> guaranteed `/faults/reset` cleanup -> `after` health recovers -> Scenario promotes to **`VERIFIED`**, Execution outcome **`PASSED`**.
3. Open **Deployment Risk**: click **Analyze PR / Release**, target `payment-service`, include config file `services/payment/retry-policy.yml`, set Staging Base URL `http://127.0.0.1:8095`, and run **Run Failure-Aware Deployment Intelligence**.
   - **Expected Outcome:** Matches the resolved outage, detects high-risk `retry` config change, automatically runs the `PAYMENT_TIMEOUT` staging experiment (`1 executed`), and renders a transparent evidence report (`PASS`/`WARNING` depending on historical/permission baseline; fails to `BLOCK` if fault recovery fails).

---

## 5. Safe Shutdown Procedure

Stop all background processes cleanly before leaving:
- Press `Ctrl+C` in each open terminal (`vite`, `shopflow`, `mvnw`, `ml-service`).
- If terminals were detached, list and stop processes cleanly:
  ```powershell
  Get-Process java,node,python -ErrorAction SilentlyContinue | Select-Object Id,ProcessName
  ```
- **Docker Compose mode (if used on Docker host):**
  ```bash
  docker compose --profile demo --profile observability down
  ```

---

## 6. Troubleshooting Common Local Errors

| Symptom | Root Cause | Immediate Fix |
|---|---|---|
| `Port 8080/5173/8090/8095 already in use` | Previous session still listening | Find PID via `Get-NetTCPConnection -LocalPort 8080 | Select OwningProcess` and `Stop-Process -Id <PID>` |
| Backend fails on startup with `IllegalStateException: Missing required security configuration` | Started with `-Dspring.profiles.active=postgres` or `prod` without env secrets | Leave default H2 local profile (unset `SPRING_PROFILES_ACTIVE`), or populate `LIVEOPS_JWT_SECRET`, `LIVEOPS_ENCRYPTION_KEY`, and `LIVEOPS_ML_SHARED_SECRET` |
| Backend Anomaly table shows `BASELINE_ZSCORE_FALLBACK` (`fallbackUsed=true`) | `< 20` baseline points OR `LIVEOPS_ML_ENABLED` is `false` OR `:8090` unreachable | Set `$env:LIVEOPS_ML_ENABLED="true"` before starting backend, start `:8090`, and push `>= 20` samples |
| ShopFlow `/telemetry/push-now` returns `401` / `403` | Wrong/revoked `X-LiveOps-Key` or service belongs to a different Application | Re-issue or verify key in **Apps & API Keys** for the same Application owning `order-service`/`payment-service` |
| Alertmanager / Webhook returns `401` / `403` | Commit `3419841` enforces `X-LiveOps-Key` / `Bearer lo_live_...` / JWT on alert webhooks, and HMAC secrets on external GitHub webhooks | Include `-H "X-LiveOps-Key: <rawKey>"` (or HMAC `X-Hub-Signature-256` on GitHub webhooks) |
| Browser shows stale team list or empty chart | Session expired (`24h` JWT) or no metrics ingested for selected range | Log out/in (or refresh runs `/api/v1/auth/refresh`) and push ShopFlow telemetry |
