# LiveOps — Security & Isolation Architecture

## 1. Authentication & Authorization
* **Passwords:** Hashed with `BCryptPasswordEncoder` (`Spring Security`).
* **JWT Bearer Auth:** Signed with HMAC-SHA (`jjwt` `0.12.6`) using `LIVEOPS_JWT_SECRET` (must be overridden to a random >= 64-character secret in production via `.env` / AWS Secrets Manager).
* **Refresh Token Lifecycle (`V5`):** Opaque `lo_rt_*` tokens stored strictly as SHA-256 hashes in `refresh_tokens`, rotated atomically on `/api/v1/auth/refresh` and revoked on `/api/v1/auth/logout`.
* **RBAC:** Four organization roles — `ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, and `VIEWER` — enforced via `@EnableMethodSecurity` (`@PreAuthorize`) across REST controllers and service-level checks (e.g., last-owner demotion guard, owner-only privileged role mutations, owner/admin-only remediation approvals).
* **WebSocket / STOMP Security:** `StompJwtChannelInterceptor` authenticates `STOMP CONNECT` via JWT, verifies tenant + incident ownership on `STOMP SUBSCRIBE` and `SEND`, and blocks `VIEWER` accounts from mutating room chat or investigation notes.

## 2. Multi-Tenant Isolation
* Every tenant-owned table includes `tenant_id`.
* Service & repository queries filter strictly by `principal.tenantId()`. Cross-tenant lookups return `404 Not Found` (preventing ID enumeration), and cross-organization analytics filter queries (`?organizationId=...`) explicitly fail with `403 Forbidden`.
* Verified in `LiveopsIntegrationTest`, `IdentityAndOrganizationTest`, `StompJwtChannelInterceptorTest`, `SafeRemediationIntegrationTest`, and `ReliabilityAnalyticsIntegrationTest`.

## 3. Ingestion, Webhook & Token Security
* **GitHub Tokens at Rest (`V12`):** Stored in `github_connections` encrypted via **AES-256-GCM** (`TokenCipher`); API responses expose only masked hints (never plaintext secrets).
* **GitHub Webhooks:** Verified with constant-time HMAC-SHA256 (`MessageDigest.isEqual`) against `X-Hub-Signature-256` when configured (`403 Forbidden` on missing/invalid signature) and protected by `UNIQUE (tenant_id, delivery_id)`.
* **Application Ingestion API Keys (`V4`):** Keys generated with `SecureRandom` (`lo_live_*`), displayed **once** on issuance or rotation, stored strictly as **SHA-256 hashes** (`key_prefix` + `key_hash`), and verified alongside application/service ownership.
* **ML Service Internal Auth:** Java backend attaches `X-LiveOps-ML-Secret` and `X-Correlation-Id`; protected `POST /ml/v1/models/train` fails closed (`401`/`403`) without valid credentials.
* **Rate Limiting:** Sliding-window `RateLimitFilter` (`RedisRateLimiter` in Compose/Prod, `InMemoryRateLimiter` locally) throttles auth, webhook, and `/api/v1/telemetry/*` traffic returning `429 Too Many Requests` with `Retry-After`.
* **PostgreSQL Profile Hardening:** `application-postgres.yml` disables `/h2-console` (`spring.h2.console.enabled=false`) and sets `liveops.allow-private-health-urls=false`.

## 4. SSRF Protection & Safe Experiment / Remediation Isolation
* **SSRF Guard (`UrlSecurityValidator`):** Validates `http`/`https` schemes and rejects loopback/link-local/site-local IPs (`127.0.0.1`, `169.254.169.254`, RFC1918) unless `liveops.allow-private-health-urls=true` is explicitly set in local dev.
* **No Arbitrary Shell Execution:** Neither ML models nor operators can inject arbitrary commands.
  * **Regression Experiments (`V11`)** allow only `SERVICE_LATENCY`, `HTTP_FAILURE`, `PAYMENT_TIMEOUT`, `QUEUE_BACKLOG`, and `DB_POOL_STRESS` targeting non-`PRODUCTION` environments, enforced by parameter bounds, concurrency locks (`409`), timeouts (`5–120s`), and guaranteed `finally`-block `/faults/reset` cleanup.
  * **Safe Remediation (`V13`)** allows only `RESTART_DEMO_SERVICE`, `PAUSE_CONTROLLED_WORKER`, `CLEAR_CONTROLLED_TEST_QUEUE`, `SCALE_DEMO_WORKER`, `SIMULATED_ROLLBACK`, and `DIAGNOSTIC_HEALTH_CHECK` with typed input bounds, non-production default guards, per-service execution locks, `ORGANIZATION_OWNER`/`ADMIN` approvals for high-risk actions, independent before/after health checks, and full audit trail in `audit_logs`.

## 5. Production Deployment Security Checklist
1. Set unique production secrets in `.env` / Secrets Manager for `LIVEOPS_JWT_SECRET` and `LIVEOPS_ML_SHARED_SECRET`.
2. Restrict `/actuator/prometheus` and `/swagger-ui.html` to internal VPC security groups / private ingress rules at the reverse proxy or ALB layer (`monitoring/prometheus.yml` scrapes internally inside Docker).
3. Restrict `LIVEOPS_CORS_ALLOWED_ORIGINS` to production frontend origin(s) only.
