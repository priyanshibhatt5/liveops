# LiveOps — Security & Isolation Architecture

## 1. Authentication & Authorization
* **Passwords:** Hashed with `BCryptPasswordEncoder` (`Spring Security`).
* **JWT Bearer Auth:** Signed with HMAC-SHA (`jjwt` `0.12.6`), secret loaded via `LIVEOPS_JWT_SECRET` environment variable (dev fallback only when unset).
* **RBAC:** `ADMIN`, `RESPONDER`, and `VIEWER` enforced via `@EnableMethodSecurity` (`@PreAuthorize`) across REST controllers.
* **WebSocket / STOMP Security:** `StompJwtChannelInterceptor` verifies the Bearer JWT on `STOMP CONNECT` and enforces on `STOMP SUBSCRIBE` that `/topic/tenants/{tenantId}/...` matches `principal.tenantId()`.

## 2. Multi-Tenant Isolation
* Every tenant-owned table includes `tenant_id`.
* Repository queries filter strictly by `principal.tenantId()`. Cross-tenant lookups return `404 Not Found` (preventing ID enumeration).
* Verified via `LiveopsIntegrationTest` and `StompJwtChannelInterceptorTest`.

## 3. Ingestion & Webhook Security
* **GitHub Webhooks:** Verified with constant-time HMAC-SHA256 (`MessageDigest.isEqual`) against `X-Hub-Signature-256` when `githubWebhookSecret` is configured (`403 Forbidden` on missing/invalid signature).
* **Application Ingestion API Keys (Phase 2):** Keys generated with `SecureRandom`, returned **once** on creation/rotation, and stored strictly as **SHA-256 hashes** (`key_prefix` + `key_hash`) to prevent plaintext credential leakage.
* **Rate Limiting (Phase 2):** Token-bucket rate limiter on `/api/auth/**` and `/api/v1/telemetry/**` backed by Redis (with in-memory fallback in lightweight mode).

## 4. SSRF Protection & Safe Experiment / Remediation Isolation
* **SSRF Guard (`UrlSecurityValidator`):** Validates `http`/`https` schemes and rejects loopback/link-local/site-local IPs (`127.0.0.1`, `169.254.169.254`, RFC1918) unless `liveops.allow-private-health-urls=true` is explicitly enabled for local development.
* **No Arbitrary Command Execution:** Neither ML models nor engineers can execute arbitrary shell commands. Remediations and regression experiments invoke only **strictly allowlisted action keys** (`ENABLE_CIRCUIT_BREAKER`, `SET_RETRY_POLICY`, `RESET_DB_POOL`, `INJECT_FAULT`, `CLEAR_FAULTS`) against registered **non-production/staging** service URLs with bounded timeouts (`<= 10s`) and concurrency caps.
* **Approval & Audit Trail:** Production-impacting remediations and failure scenarios require explicit engineer approval (`ADMIN` / `RESPONDER`), recorded in `audit_logs` with actor, timestamp, correlation ID, and before/after health verification.
