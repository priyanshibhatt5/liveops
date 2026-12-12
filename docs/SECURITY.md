# LiveOps — Security & Isolation Architecture

## 1. Authentication & Authorization
* **Passwords:** Hashed with `BCryptPasswordEncoder` (`Spring Security`).
* **JWT Bearer Auth & Key Rotation:** Signed with HMAC-SHA (`jjwt` `0.12.6`) using `LIVEOPS_JWT_SECRET` (must be overridden to a random >= 32-byte / recommended 64-char secret in production). `JwtService` supports optional `LIVEOPS_PREVIOUS_JWT_SECRET` read-only fallback verification during zero-downtime key rotation while minting all new tokens on the active key.
* **Production Fail-Fast Startup (`ProductionSecurityValidator`):** When `postgres`, `prod`, or `production` Spring profiles are active, startup **fails immediately (`IllegalStateException`)** if `LIVEOPS_JWT_SECRET`, `LIVEOPS_ENCRYPTION_KEY`, `SPRING_DATASOURCE_PASSWORD` (`prod`), or `LIVEOPS_ML_SHARED_SECRET` (when ML enabled) are missing, shorter than minimum entropy bounds, equal to dev/template placeholders, or if `LIVEOPS_ENCRYPTION_KEY` matches `LIVEOPS_JWT_SECRET`. `application-postgres.yml` and `application-prod.yml` strip all unsafe default secret fallbacks.
* **Refresh Token Lifecycle (`V5`):** Opaque `lo_rt_*` tokens stored strictly as SHA-256 hashes in `refresh_tokens`, rotated atomically on `/api/v1/auth/refresh` and revoked on `/api/v1/auth/logout`.
* **RBAC:** Four organization roles — `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, and `VIEWER` — enforced via `@EnableMethodSecurity` (`@PreAuthorize`) across REST controllers and service-level checks (e.g., last-owner demotion guard, owner-only privileged role mutations, owner/admin-only remediation approvals).
* **WebSocket / STOMP Security:** `StompJwtChannelInterceptor` authenticates `STOMP CONNECT` via JWT, verifies tenant + incident ownership on `STOMP SUBSCRIBE` and `SEND`, and blocks `VIEWER` accounts from mutating room chat or investigation notes.

## 2. Multi-Tenant Isolation
* Every tenant-owned table includes `tenant_id`.
* Service & repository queries filter strictly by `principal.tenantId()`. Cross-tenant lookups return `404 Not Found` (preventing ID enumeration), and cross-organization analytics filter queries (`?organizationId=...`) explicitly fail with `403 Forbidden`.
* Verified in `LiveopsIntegrationTest`, `IdentityAndOrganizationTest`, `StompJwtChannelInterceptorTest`, `SafeRemediationIntegrationTest`, and `ReliabilityAnalyticsIntegrationTest`.

## 3. Ingestion, Webhook & Token Security
* **GitHub Tokens at Rest (`V12`) & Encryption Key Rotation:** Stored in `github_connections` encrypted via **AES-256-GCM** (`TokenCipher`) using dedicated `LIVEOPS_ENCRYPTION_KEY` (isolated from `LIVEOPS_JWT_SECRET`). `TokenCipher` supports optional `LIVEOPS_PREVIOUS_ENCRYPTION_KEY` (and legacy `jwtSecret`) read fallback + `reencrypt()` helper for zero-downtime encryption key rotation; API responses expose only masked hints.
* **GitHub Webhooks:** Verified with constant-time HMAC-SHA256 (`MessageDigest.isEqual`) against `X-Hub-Signature-256` when configured (`403 Forbidden` on missing/invalid signature) and protected by `UNIQUE (tenant_id, delivery_id)`.
* **Application Ingestion API Keys (`V4`):** Keys generated with `SecureRandom` (`lo_live_*`), displayed **once** on issuance or rotation, stored strictly as **SHA-256 hashes** (`key_prefix` + `key_hash`), and verified alongside application/service ownership.
* **ML Service Internal Auth:** Java backend attaches `X-LiveOps-ML-Secret` and `X-Correlation-Id`; protected `POST /ml/v1/models/train` fails closed (`401`/`403`) without valid credentials.
* **Rate Limiting:** Sliding-window `RateLimitFilter` (`RedisRateLimiter` in Compose/Prod, `InMemoryRateLimiter` locally) throttles auth, webhook, and `/api/v1/telemetry/*` traffic returning `429 Too Many Requests` with `Retry-After`.
* **PostgreSQL & Prod Profile Hardening:** `application-postgres.yml` and `application-prod.yml` disable `/h2-console` (`spring.h2.console.enabled=false`) and set `liveops.allow-private-health-urls=false` (hard-enforced in `prod`/`production` profiles by `ProductionSecurityValidator`).
* **ML & ShopFlow Production Guards:** `LIVEOPS_ML_ENV=production` refuses startup without a non-placeholder `LIVEOPS_ML_SHARED_SECRET` (`>= 16` chars). `SHOPFLOW_ENV=production` unconditionally forces `allow_fault_injection=False` (returning `403`), even if `SHOPFLOW_ALLOW_FAULT_INJECTION=true` is set.

## 4. SSRF Protection & Safe Experiment / Remediation Isolation
* **SSRF Guard (`UrlSecurityValidator`):** Validates `http`/`https` schemes and rejects loopback/link-local/site-local IPs (`127.0.0.1`, `169.254.169.254`, RFC1918) unless `liveops.allow-private-health-urls=true` is explicitly set in local dev.
* **No Arbitrary Shell Execution:** Neither ML models nor operators can inject arbitrary commands.
  * **Regression Experiments (`V11`)** allow only `SERVICE_LATENCY`, `HTTP_FAILURE`, `PAYMENT_TIMEOUT`, `QUEUE_BACKLOG`, and `DB_POOL_STRESS` targeting non-`PRODUCTION` environments, enforced by parameter bounds, concurrency locks (`409`), timeouts (`5–120s`), and guaranteed `finally`-block `/faults/reset` cleanup.
  * **Safe Remediation (`V13`)** allows only `RESTART_DEMO_SERVICE`, `PAUSE_CONTROLLED_WORKER`, `CLEAR_CONTROLLED_TEST_QUEUE`, `SCALE_DEMO_WORKER`, `SIMULATED_ROLLBACK`, and `DIAGNOSTIC_HEALTH_CHECK` with typed input bounds, non-production default guards, per-service execution locks, `ORGANIZATION_OWNER`/`ADMIN` approvals for high-risk actions, independent before/after health checks, and full audit trail in `audit_logs`.

## 5. Production Secret Setup & Zero-Downtime Key Rotation
1. **Required Secrets:** Generate distinct >= 64-character random values for `LIVEOPS_JWT_SECRET`, `LIVEOPS_ENCRYPTION_KEY`, `LIVEOPS_ML_SHARED_SECRET`, `SPRING_DATASOURCE_PASSWORD`, and `GF_SECURITY_ADMIN_PASSWORD` in `.env` / AWS Secrets Manager (`.env` is gitignored; no secrets are committed).
2. **Rotating `LIVEOPS_JWT_SECRET` Zero-Downtime:**
   - Stage 1: Set `LIVEOPS_PREVIOUS_JWT_SECRET` to the retiring key and set `LIVEOPS_JWT_SECRET` to the new key; rolling restart backend tasks so new logins mint on the new key while existing active JWTs still verify via `LIVEOPS_PREVIOUS_JWT_SECRET`.
   - Stage 2: After `liveops.jwt-expiration-ms` (`24h`) elapses, clear `LIVEOPS_PREVIOUS_JWT_SECRET`.
3. **Rotating `LIVEOPS_ENCRYPTION_KEY` Zero-Downtime:**
   - Stage 1: Set `LIVEOPS_PREVIOUS_ENCRYPTION_KEY` to the retiring key and set `LIVEOPS_ENCRYPTION_KEY` to the new key; deploy backend so stored GitHub tokens decrypt transparently via fallback and new/updated connections encrypt with the new key.
   - Stage 2: Re-save or run `TokenCipher.reencrypt()` over remaining `github_connections` rows, then clear `LIVEOPS_PREVIOUS_ENCRYPTION_KEY`.
4. **Network Hardening:** Restrict `/actuator/prometheus` and `/swagger-ui.html` to internal VPC security groups / private ingress rules (`monitoring/prometheus.yml` scrapes internally inside Docker) and restrict `LIVEOPS_CORS_ALLOWED_ORIGINS` to trusted frontend origin(s) only.
