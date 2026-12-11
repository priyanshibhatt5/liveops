# LiveOps Infrastructure (`infrastructure/`)

## Environment Constraints & Modes

| Mode | Target Machine | Components |
|---|---|---|
| **Lightweight Local Mode (`local/`)** | Windows 10 (3.91 GB RAM, no Docker) | Spring Boot (`-Xmx512m`, H2 PostgreSQL-mode, in-process Outbox, in-memory presence/rate-limit) + Python FastAPI `ml-service` + Python FastAPI `shopflow` + Vite React |
| **Full Containerized Mode (`../docker-compose.yml`)** | Linux / Cloud / 8+ GB RAM Docker hosts & GitHub Actions CI | PostgreSQL 16 + Redis 7 + Apache Kafka 3.8 + Prometheus + Grafana + Backend + Frontend (+ ML & ShopFlow containers) |
| **AWS Target (`aws/`)** | Production SaaS | ALB + ECS Fargate + RDS PostgreSQL + ElastiCache Redis + MSK Kafka + CloudWatch/Prometheus |
