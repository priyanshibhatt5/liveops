# LiveOps — Technical Interview & Final Evaluation Preparation (80 Q&A)

**Baseline Commit:** `3419841`  
Every answer below references exact classes, tables, configs, and trade-offs implemented in this repository.

---

## Part 1: Java & Spring Boot Backend (30 Questions)

1. **Why is LiveOps a Modular Monolith rather than microservices?**  
   In `com.liveops.modules.*`, 16 domains share one Spring Boot JVM (`LiveopsBackendApplication`) so multi-table ACID transactions (e.g., Incident + Timeline Event + Outbox + AuditLog) execute locally without 2PC/Sagas while keeping local heap usage <= 512 MB.

2. **How are HTTP security filters ordered in `SecurityConfig`?**  
   `CorrelationIdFilter` (MDC correlation ID) -> `RateLimitFilter` (sliding window throttle) -> `JwtAuthenticationFilter` (`Bearer` JWT) -> `ApiKeyAuthenticationFilter` (`X-LiveOps-Key` or `Bearer lo_live_...`) -> `UsernamePasswordAuthenticationFilter`.

3. **How does `ApiKeyAuthenticationFilter` support both custom agents and native Alertmanager without colliding with JWTs?**  
   If `X-LiveOps-Key` is absent, `resolveIngestionKey()` inspects `Authorization: Bearer ...` **only** when the token begins with `lo_live_` (`LIVEOPS_KEY_PREFIX`). Normal `eyJ...` JWTs skip API-key lookup and are validated by `JwtAuthenticationFilter`.

4. **How do you implement zero-downtime JWT signing key rotation?**  
   `JwtService` always signs new JWTs with active `signingKey` (`LIVEOPS_JWT_SECRET`), while `parseToken()` falls back to `previousSigningKey` (`LIVEOPS_PREVIOUS_JWT_SECRET`) if primary signature verification throws `JwtException`.

5. **How do refresh tokens work (`RefreshTokenService`)?**  
   Opaque `lo_rt_*` tokens generated via `SecureRandom` (32 bytes) are stored exclusively as SHA-256 hashes in `refresh_tokens`. `rotate()` revokes the presented token and mints a fresh pair in one `@Transactional` method; `logout` calls `revokeIfPresent()`.

6. **How is RBAC enforced cleanly without scattering if-statements?**  
   Spring Security `@EnableMethodSecurity` with `@PreAuthorize` on controllers (`ORGANIZATION_OWNER`, `ADMIN`, `ENGINEER`, `VIEWER`) combined with domain guards (e.g., `OrganizationService` prevents demoting/removing the last `ORGANIZATION_OWNER` and restricts privileged role changes to Owners).

7. **Why does LiveOps enable Java 21 Virtual Threads (`spring.threads.virtual.enabled=true`)?**  
   LiveOps executes blocking JDBC calls and synchronous `java.net.http.HttpClient` health/remediation/experiment probes (`MonitoredServiceService`, `AllowlistedRemediationExecutor`, `ShopFlowIsolatedFaultAdapter`). Virtual threads allow hundreds of concurrent blocking I/O calls without inflating platform thread pools.

8. **How is the Incident State Machine enforced?**  
   `IncidentStatus.canTransitionTo(target)` validates every transition inside `Incident` entity methods (`acknowledge`, `startInvestigation`, `resolve`, `reopen`), rejecting illegal jumps (`RESOLVED -> ACKNOWLEDGED`) with `IllegalStateException` -> `400 Bad Request`.

9. **How do you prevent lost updates when two engineers modify an incident simultaneously?**  
   `Incident` and `IncidentSharedNotes` both carry `@Version` (`long version`). Concurrent edits cause Hibernate `ObjectOptimisticLockingFailureException` (mapped to HTTP `409 Conflict` in shared notes).

10. **Explain `PROPAGATION_REQUIRES_NEW` inside `AlertIngestionService.persistAlertIdempotently`.**  
    Each alert insert executes in `requiresNewTx`. If two concurrent webhooks collide on `uq_alert_tenant_idempotency`, PostgreSQL throws `DataIntegrityViolationException`, rolling back *only* that inner alert insert so the service safely catches it, fetches the winner row, and returns `duplicate=true`.

11. **How does `TelemetryService` ingest high-volume metric batches without OOM?**  
    `ingestMetricBatch` caps batches (`max-batch-size=250`), validates each item individually (supporting HTTP `207 Multi-Status` partial failures), and inserts via `JdbcTemplate.batchUpdate` in chunks of `JDBC_CHUNK_SIZE=100` rather than retaining huge Hibernate entity graphs in L1 cache.

12. **How does `TelemetryService` validate time-series bounds and schemas?**  
    Enforces regex `METRIC_NAME_PATTERN`, `ALLOWED_UNITS` (`ms`, `percent`, `count`, etc.), rejects `NaN`/`Infinity`, caps label counts (`<= 20`) & bytes (`<= 4096`), and checks `recordedAt` is neither > 90 days old nor > 10 minutes in the future.

13. **What happens during concurrent alert ingestion with identical fingerprints?**  
    `IncidentService.ingestAlertInternal` acquires an in-process Striped/ConcurrentHashMap lock keyed on `tenantId + ":" + fingerprint` so simultaneous firing webhooks attach cleanly to one active `Incident` instead of creating duplicates.

14. **How does STOMP WebSocket authentication differ from REST authentication?**  
    Browser WebSocket upgrades don't carry custom HTTP headers cleanly across all environments, so `/ws` permits handshake and `StompJwtChannelInterceptor.preSend` authenticates `STOMP CONNECT` `Authorization: Bearer ...` native header, then enforces tenant/incident checks on `SUBSCRIBE` and `SEND`.

15. **What happens when an engineer opens an Incident Room and disconnects briefly?**  
    `app.tsx`/`ws.ts` uses STOMP heartbeat (`[10000, 10000]`) and auto-reconnect. Upon reconnect, the UI queries `GET /api/v1/incidents/{id}/room?after=<timestamp>` and appends only missed events, while `clientMessageId` `UNIQUE(tenant_id, incident_id, client_message_id)` guarantees zero duplicate chat messages on retry.

16. **How is cross-instance STOMP scaling handled?**  
    Behind `@ConditionalOnProperty("liveops.redis-enabled")`: `LocalStompBroadcaster` pushes directly to `SimpMessagingTemplate`, whereas `RedisStompBroadcaster` publishes to Redis Pub/Sub so all pods broadcast to their locally connected WebSocket clients.

17. **Why does `SafeRemediationService` run health verification *after* action execution succeeds?**  
    `SafeRemediationService.runRemediationAsync` treats a `200 OK` from the handler (`cmdSucceeded`) as insufficient. Step 3 probes `remediationExecutor.probeHealth()` (`afterHealth`); status becomes `COMPLETED` **only** when `afterHealth.healthy() && errorRatePct <= 5.0 && faultsCleared`. Otherwise it persists `FAILED`.

18. **How does `SafeRemediationService` prevent two operators from remediating the same service at once?**  
    `activeServiceRemediations.putIfAbsent(exec.getServiceId(), executionId)` returns non-null if an execution is active, immediately throwing `ConflictException` (`409`). Released inside `finally`.

19. **How does `SafeRemediationService` enforce hard timeouts without leaving `RUNNING` zombie rows?**  
    `timeoutScheduler.schedule(...)` cancels the worker `Future` after `[5..120]`s and sets `timedOut=true`. The worker `finally` block clears `Thread.interrupted()`, commits `TIMED_OUT` (unless already `COMPLETED` & `recoveryVerified`), logs to the incident timeline, and releases `activeServiceRemediations`.

20. **How does `RegressionScenarioService` guarantee target fault cleanup even on timeout or failure?**  
    In `runIsolatedExperiment`, any injected fault sets `faultInjected=true`. Inside `finally`, `Thread.interrupted()` is cleared *first* so `faultExecutor.resetAllowlistedFaults()` still executes cleanly over HTTP before finishing the execution record.

21. **Can `CANDIDATE` regression scenarios execute immediately?**  
    No. `RegressionScenarioService.executeScenario` checks `status == APPROVED || status == VERIFIED`, forcing engineer review before execution. Scenarios only promote to `VERIFIED` after `ExperimentVerificationEvaluator` confirms both fault reproduction and recovery.

22. **How does `DeploymentIntelligenceService` analyze GitHub PRs?**  
    It merges payload `changedFiles` with live GitHub REST API `/pulls/{pr}/files` (via `GitHubApiClient` using decrypted token), feeds files through `ChangeImpactAnalyzer` (detecting high-risk tokens like `retry`, `pool`, `timeout`, `migration`), matches tenant historical outages, and runs matching staging scenarios.

23. **Could `calculatePolicyDecision` still return `PASS` if an executed experiment fails?**  
    No. Even if a custom `DeploymentPolicy` sets `blockOnFailedExperiment=false`, `DeploymentIntelligenceService` elevates `detScore` and adds `warnReasons`, ensuring failed experiments result in `BLOCK` or `WARNING`, never `PASS`.

24. **Why is `spring.jpa.open-in-view=false` configured in `application.yml`?**  
    Prevents Hibernate sessions from staying open across JSON serialization or slow outbound HTTP calls in controllers, avoiding connection pool starvation.

25. **How does `GlobalExceptionHandler` prevent leaking stack traces while preserving debuggability?**  
    Maps exceptions (`BadRequestException`, `NotFoundException`, `ConflictException`, `AccessDeniedException`) to structured JSON `{timestamp, status, error, message, correlationId}` without raw stack dumps, using `MDC` correlation IDs to trace logs.

26. **How does `TelemetryRetentionScheduler` avoid heap exhaustion on cleanup?**  
    Executes direct bulk SQL/JPQL deletes indexed on `ingested_at`/`received_at`/`detected_at` inside scheduled tasks (`cleanup-enabled=true`), rather than loading `List<MetricSample>` entities into JVM memory.

27. **Why does `ProductionSecurityValidator` use `InitializingBean`?**  
    Fails application startup immediately (`IllegalStateException`) if `postgres`/`prod` profiles run with missing secrets, dev placeholders, `jwtSecret == encryptionKey`, or `allowPrivateHealthUrls=true` in `prod`.

28. **How does `MlClientService` protect backend latency when ML hangs or crashes?**  
    Configured timeouts (`1s` connect, `6s` read) and a stateful circuit breaker (`3` consecutive failures opens for `30s`), immediately routing calls to Java Z-score/rule fallbacks without queuing threads.

29. **How does `AnalyticsController` (`/api/v1/analytics/reliability`) compute MTTR and MTTA?**  
    Queries stored `incidents` in SQL/Java filtered by tenant, `[from, to]`, `applicationId`, `serviceId`, and `severity` (no mocked fixtures), computing average acknowledgment duration (`acknowledgedAt - createdAt`) and resolution duration (`resolvedAt - createdAt`).

30. **Why expose both `/api/*` and `/api/v1/*` mappings on core controllers?**  
    Preserves backward compatibility for early integration clients (`/api/incidents`, `/api/services`) while standardizing Phase 2+ contracts cleanly under `/api/v1/*` and OpenAPI (`/v3/api-docs`).

---

## Part 2: Database & Distributed Systems (15 Questions)

31. **Why Flyway over `hibernate.ddl-auto=update`?**  
    `ddl-auto=validate` guarantees JPA entities strictly match deterministic, peer-reviewed SQL migrations (`V1`–`V13`) across both H2 and PostgreSQL 16.
32. **Explain why H2 green tests aren't enough to prove PostgreSQL compatibility.**  
    H2 differs in native locking, JSON handling, and index rules. LiveOps avoids proprietary SQL and validates `V1`–`V13` on real `postgres:16-alpine` via `PostgresTestcontainersTest` in CI.
33. **How do you prevent duplicate Alertmanager webhooks at the database level?**  
    `V6` enforces `UNIQUE (tenant_id, idempotency_key)` (`uq_alert_tenant_idempotency`) computed deterministically from tenant + service + normalized fingerprint + status + `startsAt` + `endsAt`.
34. **How do you handle alert grouping without losing individual alert history?**  
    Every incoming alert inserts a persistent `AlertRecord` (`alert_records` with `group_key`) linked via `incident_id` to a single correlated active `Incident`, incrementing `alertCount` on `incidents`.
35. **Why use the Transactional Outbox (`outbox_events`) instead of publishing to Kafka inside `IncidentService`?**  
    Publishing inside `@Transactional` risks either sending Kafka messages for a rolled-back DB transaction or losing Kafka events if the broker blips after DB commit. Writing `outbox_events` in the same DB transaction guarantees atomic persistence before async `OutboxService` relay.
36. **How does LiveOps handle poisoned messages in Kafka / Outbox?**  
    `OutboxService` retries with exponential backoff (`2^attempts` seconds); once retries exhaust, it writes to `dead_letter_events` (`V8`), while `KafkaIncidentConsumer` listens on `liveops.incidents.dlq`. Admins replay cleanly via `POST /api/outbox/dead-letters/{id}/replay`.
37. **How is Kafka consumer idempotency implemented?**  
    `KafkaIncidentConsumer.onIncidentEvent` hashes the payload (`SHA-256`) and performs `stateStore.putIfAbsent("kafka:msg:" + hash, "1", 6h)` (Redis `SETNX` in Compose, in-memory TTL locally) to drop duplicate broker deliveries.
38. **Why store `tenant_id` on every child table instead of joining up to `tenants`?**  
    Allows single-table indexed predicates (`findByIdAndTenantId`, composite indexes starting with `tenant_id`) across alerts, logs, metrics, and audit logs without expensive multi-hop joins.
39. **Why did `GET` cross-tenant lookups return `404` in some services and `403` in others?**  
    Resource ID lookups (`findByIdAndTenantId`) return `404 Not Found` to prevent tenant ID enumeration across UUIDs; explicit tenant claims (`?organizationId=...`, mismatched `X-LiveOps-Key` `applicationId`) return `403 Forbidden` and emit audit logs.
40. **How is the service dependency cycle check enforced?**  
    `ServiceDependencyService.addDependency` runs a BFS reachability check (`reaches(tenantId, targetId, sourceId)`) before inserting `service_dependencies`, rejecting cyclic edges (`400 Bad Request`).
41. **How is concurrent shared-note editing protected across two browser tabs?**  
    `IncidentSharedNotes` holds `@Version`. `updateSharedNotes` compares client `expectedVersion` (or Hibernate catches stale update), returning `409 Conflict` rather than silently overwriting the teammate's text.
42. **What prevents the Ops Console `/api/outbox/relay` endpoint from leaking events across tenants?**  
    Audited & fixed in `6c5cf1d`: `OperationsController` calls `outboxService.relayPendingForTenant(principal.tenantId())`, querying `findTop25ByStatusAndNextAttemptAtLessThanEqualAndIncidentTenantIdOrderByCreatedAtAsc`.
43. **Why keep heavy metric batches out of JPA `saveAll()`?**  
    `TelemetryService` uses `JdbcTemplate.batchUpdate` chunks of 100 to skip Hibernate dirty-checking, entity-state tracking, and `equals`/`hashCode` overhead on time-series inserts.
44. **What prevents a rate limiter bypass when scaling horizontally?**  
    `RateLimitFilter` delegates to `RateLimiter`: locally `InMemoryRateLimiter`, and in multi-pod Compose/Prod `RedisRateLimiter` (`liveops.redis-enabled=true`) so sliding counters are shared globally across backend instances.
45. **How does `DeploymentAssessment` preserve immutable release audit evidence?**  
    Each assessment snapshots `policy_applied_json`, `changed_files_json`, `matched_incidents_json`, `experiment_results_json`, and `experiments_actually_executed` at evaluation time rather than dynamically re-linking mutable policy rows later.

---

## Part 3: Application Security (15 Questions)

46. **How are Application Ingestion API Keys secured at rest and in transit?**  
    Generated with `SecureRandom`, prefixed `lo_live_`, shown **once** in `CreatedApiKeyView.rawKey()`, and stored solely as SHA-256 `key_hash` + short `key_prefix` in `ingestion_api_keys`.
47. **What prevents an API key from Tenant A's App 1 ingesting metrics into App 2 or Tenant B?**  
    `TelemetryService.validateServiceOwnership` and `AlertIngestionService` compare `ApiKeyPrincipal.tenantId()` AND `applicationId()` against the target `MonitoredService`, logging `INGESTION_OWNERSHIP_DENIED` to `audit_logs` and throwing `403`.
48. **What vulnerability did the security pass fix on `/api/webhooks/alerts/{serviceKey}` and `/api/v1/webhooks/alertmanager/{serviceKey}`?**  
    Both previously sat under `permitAll()`, allowing unauthenticated callers holding only a `serviceKey` to create incidents. Commit `3419841` removed `permitAll()`, enforced `X-LiveOps-Key` / `Bearer lo_live_...` / tenant JWT (`ENGINEER+`) auth, and added `401`/`403` tests.
49. **Why is `TokenCipher` forbidden from reusing `LIVEOPS_JWT_SECRET` in production?**  
    `ProductionSecurityValidator` rejects startup if `jwtSecret.equals(encryptionKey)`. Key separation limits blast radius: compromising JWT signing doesn't compromise stored GitHub OAuth tokens encrypted with AES-256-GCM (`github_connections`).
50. **How do you rotate `LIVEOPS_ENCRYPTION_KEY` without breaking connected GitHub repositories?**  
    `TokenCipher` encrypts new tokens with the primary key and decrypts with primary first, falling back to `LIVEOPS_PREVIOUS_ENCRYPTION_KEY` during migration, with `reencrypt()` available to upgrade stored rows before retiring the old key.
51. **How are GitHub webhooks authenticated and replay-protected?**  
    Constant-time HMAC-SHA256 (`MessageDigest.isEqual`) against `X-Hub-Signature-256` (rejecting missing webhook secrets too at `3419841`), plus `UNIQUE (tenant_id, delivery_id)` deduplicating `X-GitHub-Delivery`.
52. **How does LiveOps stop SSRF attacks when users register health check or runbook URLs?**  
    `UrlSecurityValidator.validateOutboundUrl` restricts schemes to `http`/`https` and blocks loopback (`127.0.0.1`), link-local (`169.254.169.254` AWS IMDS), and RFC1918 private IPs whenever `liveops.allow-private-health-urls=false` (hard-enforced in `prod` profiles).
53. **Could an attacker use an AI model or Runbook UI to run arbitrary shell commands on the server?**  
    No. Both `RegressionScenarioService` and `SafeRemediationService` map typed `enum` actions (`ExperimentFailureType`, `RemediationActionType`) with strict integer/string bounds to fixed HTTP adapters—zero `ProcessBuilder` / `Runtime.exec()`.
54. **What prevents accidental fault injection against a live production system?**  
    `RegressionScenarioService` blocks `PRODUCTION` target environments (`normalizeAndValidateEnvironment`) and `DeploymentIntelligenceService.isUrlProductionLike` skips production URLs. Additionally, `ShopFlowSettings` forces `allow_fault_injection=False` (`403`) whenever `SHOPFLOW_ENV=production`.
55. **How is ShopFlow prevented from tampering with LiveOps's database?**  
    ShopFlow (`:8095`) has zero JDBC/PostgreSQL credentials and communicates exclusively over public HTTP APIs using an `X-LiveOps-Key`.
56. **How is the Python ML training endpoint (`POST /ml/v1/models/train`) protected?**  
    `verify_training_auth` requires `X-LiveOps-Admin-Key` / `X-LiveOps-ML-Secret` matching configured server secrets, failing closed (`403`/`401`) if unconfigured or mismatched, and `LIVEOPS_ML_ENV=production` refuses boot if `LIVEOPS_ML_SHARED_SECRET` is weak.
57. **Could a `VIEWER` user send STOMP chat messages or approve a remediation?**  
    No. `StompJwtChannelInterceptor` blocks `VIEWER` `SEND` frames on war-room actions, REST endpoints enforce `@PreAuthorize` (`ENGINEER+` for mutations, `ORGANIZATION_OWNER`/`ADMIN` for approvals & audit logs).
58. **Why enforce ownership inside `StompJwtChannelInterceptor` on `SUBSCRIBE`?**  
    Without `SUBSCRIBE` topic checks, any valid JWT from Tenant B could subscribe to `/topic/tenants/<tenantA>/incidents/<id>`. The interceptor parses the topic UUID and checks `principal.tenantId().equals(requestedTenantId)` + DB incident ownership.
59. **Where is password hashing configured?**  
    `BCryptPasswordEncoder` in `SecurityConfig` hashes passwords inside `AuthService.register` and `createMember`. Raw passwords are never logged or returned in DTOs.
60. **What guards exist against accidental dev secrets leaking into PostgreSQL/AWS deployments?**  
    `application-postgres.yml` and `application-prod.yml` strip fallback defaults, `.env` is gitignored, and `ProductionSecurityValidator` rejects known template/dev strings (`liveops-dev-...`, `replace-with-...`) with startup failure.

---

## Part 4: AI / ML Engine (10 Questions)

61. **Why did `IsolationForest` alone miss `queue_backlog` anomalies in `ml-v1.0.0`, and how was it fixed?**  
    Healthy ShopFlow training rows had zero variance on `worker_queue_depth` (`0`), `db_pool_usage_pct` (`10`), and `error_rate_pct` (`0`), giving tree cuts very weak separation on moderate isolated queue climbs (`0.0417` recall). Combining `IsolationForest` with RBF `OneClassSVM(nu=0.02)` on scale-floored features (`ml-v1.1.0`) lifted synthetic `queue_backlog` recall to `1.0000` (`24/24`) while ignoring noise `q <= 4`.
62. **How do you prevent train/test data leakage across correlated telemetry rows?**  
    `train.py` splits episodes via **`GroupShuffleSplit` on `episode_id`** (`42` train vs `18` test episodes, zero shared episodes) and fits `StandardScaler`, `IsolationForest`, and `OneClassSVM` solely on `y == 0` rows inside the training fold.
63. **What causes the synthetic evaluation F1 (`0.9917`) and ROC-AUC (`1.0`), and why shouldn't you claim this as real-world accuracy?**  
    Synthetic ShopFlow fault episodes transition abruptly at `step == fault_start` from tight healthy bounds to severe fault values, and recurrence labels follow a synthetic linear equation with small Gaussian noise. Therefore `eval_report.json` flags `"syntheticShopFlowEvaluation": true` to prevent misrepresenting lab separability as production SLA performance.
64. **What happens when telemetry history has fewer than 20 points?**  
    Python ML returns `insufficientData=true, isAnomaly=false, fallbackUsed=true` (stopping false cold-start alerts); Java `BaselineAnomalyService` also enforces `< 10` baseline skip (`MIN_BASELINE_SAMPLES=10`) and Z-score `>= 3.0` between 10–19 points.
65. **How does incident fingerprinting match similar outages when UUIDs, timestamps, or IPs differ?**  
    `similarity.py` applies regex `NOISE_PATTERN` to strip UUIDs, ISO timestamps, IPs, and units before normalizing tokens, computing a 24-char SHA-256 signature and TF-IDF cosine vectors clustered via `AgglomerativeClustering(metric="cosine")`.
66. **Why does Root-Cause Ranking return separate `evidence` and `hypotheses` arrays plus a caveat?**  
    Temporal co-occurrence, topology edges, and anomalous metrics indicate correlation, not proven causality. `root_cause.py` explicitly labels inferred causes as hypotheses and attaches `CORRELATION_CAVEAT`.
67. **Why does Recurrence Risk refuse ML probabilities when `pastIncidentCount30d < 5` or `resolvedCount30d < 2`?**  
    Logistic regression probabilities on tiny sample counts mislead engineers. When sparse, `recurrence.py` sets `recurrenceProbability=None, insufficientData=true, riskBand="INSUFFICIENT_DATA"` and surfaces transparent `RULE_BASED_HEURISTIC` triage points.
68. **Does Remediation Ranking invent historical success rates when no execution history exists?**  
    No. `remediation.py` reports `insufficientHistory=true` with explicit uncertainty notes until verified `remediation_executions` outcomes exist.
69. **What happened on GitHub Actions CI when `scikit-learn` upgraded to `1.10.0`, and how was it prevented permanently?**  
    Unpinned `scikit-learn>=1.5.0` broke pickled `1.9.1` tree `__cinit__` signatures (`HTTP 500`). Fixed in `6c5cf1d` by pinning exact versions (`scikit-learn==1.9.1`), recording `sklearnVersion` in `eval_report.json`, and adding automatic retrain recovery in `LazyModelBundle.ensure_loaded()`.
70. **Can ML output alone block a production deployment in LiveOps?**  
    Never. `mlRiskScore` contributes only `0.18` blend weight in `DeploymentIntelligenceService.calculatePolicyDecision`; deterministic `BLOCK` requires real failed staging experiments or concrete historical/config breaches crossing policy thresholds.

---

## Part 5: Architecture & Project Defense (10 Questions)

71. **Why build ShopFlow as a separate app instead of mocking incidents in LiveOps controllers?**  
    Proves telemetry schemas (`X-LiveOps-Key`), Prometheus scraping (`/metrics`), Alertmanager payloads, and HTTP recovery handlers work end-to-end across process boundaries without backdoor DB inserts.
72. **How do you defend using H2 locally while targeting PostgreSQL in production?**  
    Verified resource audit showed ~4 GB Windows RAM and no local Docker; portable Flyway `V1`–`V13` migrations (`H2 MODE=PostgreSQL` locally + `PostgresTestcontainersTest` against `postgres:16-alpine` on GitHub CI) validate real Postgres behavior on every push.
73. **What is LiveOps's biggest engineering contribution over tools like PagerDuty or Better Stack?**  
    Traditional incident tools end at "Incident Resolved". LiveOps closes the loop from resolved outages -> versioned regression scenarios -> isolated staging verification -> automated PR/release risk gating.
74. **Why avoid calling an LLM API to judge deployments or generate shell commands?**  
    LLMs are non-deterministic, slow, and unsafe for shell execution or release governance. Deterministic policy rules, allowlisted enums, and reproducible Fault Experiments ensure auditability and safety.
75. **How would LiveOps scale horizontally across multiple Kubernetes pods?**  
    Enable `postgres` + `LIVEOPS_REDIS_ENABLED=true` + `LIVEOPS_KAFKA_ENABLED=true`: PostgreSQL handles transactional state, Redis shares rate limits, STOMP Pub/Sub (`RedisStompBroadcaster`), presence, and Kafka deduplication, and Kafka distributes async incident processing.
76. **What limitations remain before operating LiveOps as a public SaaS product?**  
    Multi-node Redis STOMP + Kafka failover load benchmarks, live external GitHub.com OAuth / Slack / SMTP secret integration testing, and real-world telemetry retraining for ML models.
77. **What happens if the Python ML process crashes in the middle of a traffic spike?**  
    Java `MlClientService`'s circuit breaker opens after 3 failures for 30s; `BaselineAnomalyService` and `IncidentIntelligenceService` degrade seamlessly to Java Z-score and heuristic/rule scoring with zero dropped telemetry.
78. **How do you prove during a live demo that release blocking uses real test outcomes?**  
    In `DeploymentIntelligenceIntegrationTest` (`fullPaymentRetryPrFlow...`) and staging UI flows: when ShopFlow's recovery fails cleanup, the staging `PAYMENT_TIMEOUT` experiment returns non-`PASSED`, flipping `DeploymentAssessment.decision` from `PASS` to `BLOCK` with attached before/during/after probe metrics.
79. **How did you ensure frontend charts aren't hardcoded SVG mocks?**  
    Verified in `frontend/tests/ui-and-api.test.tsx`: `OverviewBento` renders explicit empty states when `/api/v1/analytics/reliability` returns zero incidents and plots real time-series buckets (`30 days`/`14 days`/`7 days`) from backend data.
80. **If asked to add a new allowlisted remediation action tomorrow, which exact files change?**  
    Add enum + input schema to `RemediationActionType.java`, implement bounded HTTP dispatch inside `AllowlistedRemediationExecutor.java`, add target handler in ShopFlow (`simulator.py` / `main.py`), update UI parameter hints in `RemediationPanel.tsx`, and add an integration test in `SafeRemediationIntegrationTest.java`.
