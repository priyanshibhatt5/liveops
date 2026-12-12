# AWS-Compatible Deployment Topology (`aws/`)

LiveOps maps cleanly to managed AWS services without code rewrites because configuration is externalized via environment variables (`application-postgres.yml`):

1. **Compute:** ECS Fargate (or EC2 Docker Compose for budget demos) behind an Application Load Balancer (`ALB`) with sticky/WebSocket upgrade support (`/ws`).
2. **Database:** Amazon RDS for PostgreSQL 16 (`SPRING_DATASOURCE_URL`, Flyway runs automatically on boot).
3. **Cache & Pub/Sub:** Amazon ElastiCache for Redis (`LIVEOPS_REDIS_ENABLED=true`, powers presence, rate limiting, and multi-node STOMP broadcast).
4. **Event Streaming:** Amazon MSK (Kafka) (`LIVEOPS_KAFKA_ENABLED=true`, `SPRING_KAFKA_BOOTSTRAP_SERVERS`).
5. **Secrets:** AWS Secrets Manager / SSM Parameter Store injected into `LIVEOPS_JWT_SECRET`, `LIVEOPS_ML_SHARED_SECRET`, `LIVEOPS_GITHUB_CLIENT_SECRET`, and RDS credentials. Never deploy default development fallback secrets.
6. **Health Checks & Observability:**
   - ALB target group health check: `GET /actuator/health` (`200 OK`, checking DB + optional Redis health).
   - ML sidecar / ECS task health check: `GET /health` (`200 OK`).
   - Metrics & Structured Logging: `/actuator/prometheus` scraped by Amazon Managed Service for Prometheus + Grafana; console logs include `%X{correlationId}` (`X-Correlation-Id`) ready for CloudWatch Logs / OpenSearch aggregation.
7. **Backup & Recovery Guidance:**
   - **PostgreSQL (RDS):** Enable automated daily snapshots (7–35 day retention) + Point-In-Time Recovery (`PITR`) via WAL archiving. Before major migrations or incident drills, capture an on-demand snapshot or `pg_dump -Fc "$SPRING_DATASOURCE_URL" > liveops_backup.dump`.
   - **Flyway Schema Safety:** Flyway (`V1`–`V13`) runs forward-only migrations idempotently; verify restores into a staging DB with `pg_restore` and validate `flyway_schema_history`.
   - **High-Churn Telemetry Pruning:** Automated `TelemetryRetentionScheduler` purges aged `metric_samples`, `service_logs`, `alert_records`, and `anomaly_detections` rows hourly based on retention env vars (`14d`/`7d`/`30d`/`30d`).
   - **Secrets Rotation:** Rotating ingestion API keys uses zero-downtime `POST /api/v1/applications/{appId}/api-keys/{keyId}/rotate`; rotating `LIVEOPS_JWT_SECRET` should be planned alongside re-encrypting or re-authorizing stored `github_connections`.
