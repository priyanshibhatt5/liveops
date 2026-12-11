# AWS-Compatible Deployment Topology (`aws/`)

LiveOps maps cleanly to managed AWS services without code rewrites because configuration is externalized via environment variables (`application-postgres.yml`):

1. **Compute:** ECS Fargate (or EC2 Docker Compose for budget demos) behind an Application Load Balancer (`ALB`) with sticky/WebSocket upgrade support (`/ws`).
2. **Database:** Amazon RDS for PostgreSQL 16 (`SPRING_DATASOURCE_URL`, Flyway runs automatically on boot).
3. **Cache & Pub/Sub:** Amazon ElastiCache for Redis (`LIVEOPS_REDIS_ENABLED=true`, powers presence, rate limiting, and multi-node STOMP broadcast).
4. **Event Streaming:** Amazon MSK (Kafka) (`LIVEOPS_KAFKA_ENABLED=true`, `SPRING_KAFKA_BOOTSTRAP_SERVERS`).
5. **Secrets:** AWS Secrets Manager / SSM Parameter Store injected into `LIVEOPS_JWT_SECRET`, DB credentials, and GitHub webhook secrets.
6. **Observability:** `/actuator/prometheus` scraped by Amazon Managed Service for Prometheus + Grafana.
