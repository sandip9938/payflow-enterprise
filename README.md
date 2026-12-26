# FinTech – PayFlow Enterprise

> **Status:** Complete **6-Service Microservices Platform** scaffolded (`payflow-common`, `api-gateway`, `identity-kyc-service` with Issues #1–#7, plus ready skeletons for `wallet-ledger-service`, `payment-service`, `merchant-service`, `notification-webhook-service`)
> **Architecture:** Multi-Module Maven Microservices · Database-per-Service · Double-Entry Ledger · Transactional Outbox
> **Stack:** Java 21 · Spring Boot 3.4 · Spring Cloud Gateway 2024.0 · Spring Security 6 · Spring Data JPA · PostgreSQL 16 · Flyway · Maven · Docker · Angular 18+ (Milestone 7, after backend)

---

## Overview

**PayFlow Enterprise** is an industry-grade **Digital Wallet, Double-Entry Ledger, and Merchant Payment Orchestration Platform** built solo, issue-by-issue, using real FinTech engineering practices:

- **Immutable Double-Entry Ledger** (`DEBIT` / `CREDIT` journals balancing to zero, `NUMERIC(19, 4)` + `BigDecimal`)
- **Idempotent Money-Moving APIs** (`Idempotency-Key` with SHA-256 request hash verification)
- **Concurrency & Deadlock Safety** (deterministic ascending `account_id` `PESSIMISTIC_WRITE` row locking)
- **Payment State Machine** (`INITIATED → PENDING → PROCESSING → SUCCEEDED / FAILED / PARTIALLY_REFUNDED / REFUNDED / REVERSED`)
- **Reliable Webhooks via Transactional Outbox** (HMAC-SHA256 signatures, exponential backoff, `FOR UPDATE SKIP LOCKED`)
- **Role-Based Access Control** (`ROLE_USER`, `ROLE_MERCHANT`, `ROLE_ADMIN`, `ROLE_AUDITOR`) with short-lived JWT + rotating hashed refresh tokens
- **Compliance & Operations** (KYC tiers, velocity/risk alerts, immutable audit logs, daily ledger reconciliation)

*(Note: Features listed above represent the planned roadmap. Check closed issues and merged PRs for currently implemented & verified functionality.)*

---

## Microservices Structure

| Module | Type | Port | Database | Responsibility | Status |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `libs/payflow-common` | Shared Library JAR | — | — | `BaseEntity`, `ClockConfig`, `CorrelationIdFilter`, `GlobalExceptionHandler` (RFC 7807), `PayFlowException*`, `PagedResponse`, `MoneyUtils` | Implemented |
| `services/api-gateway` | Spring Cloud Gateway | `8080` | — | Edge routing, `X-Correlation-Id` propagation/sanitization, Actuator probes | Implemented |
| `services/identity-kyc-service` | Microservice | `8081` | `payflow_identity` | Identity, BCrypt(12), JWT + rotating refresh tokens, RBAC, KYC (upcoming) | Auth Implemented (Issues #5–#7) |
| `services/wallet-ledger-service` | Microservice | `8082` | `payflow_ledger` | Accounts, double-entry `journal_transactions` & `ledger_entries` (ACID core) | Scaffolded (ready for M3 issues) |
| `services/payment-service` | Microservice | `8083` | `payflow_payment` | Payments, idempotency, state machine, risk, audit, outbox | Scaffolded (ready for M4/M6 issues) |
| `services/merchant-service` | Microservice | `8084` | `payflow_merchant` | Merchants, hashed API keys, S2S payments, settlements | Scaffolded (ready for M5 issues) |
| `services/notification-webhook-service` | Microservice | `8085` | `payflow_webhook` | Async HMAC-SHA256 webhook delivery with retries & DLQ | Scaffolded (ready for M5 issues) |

---

## Documentation

- [Architecture & Engineering Blueprint](docs/architecture.md) — Business analysis, ADRs, Mermaid diagrams, 18-table PostgreSQL schema, API catalog, security & logging strategy
- [Development Roadmap & GitHub Backlog](docs/roadmap.md) — 8 Milestones (incl. **M8: Technical BA, Analytics & UAT Pack**), strict 16-step Git workflow, labels, and all 39 issues

---

## Branching Strategy

- `main` — Production-ready releases only
- `develop` — Integration branch (PR-only, no direct pushes)
- `feature/issue-XX-short-name` — Individual feature branches
- `fix/issue-XX-short-name` — Individual bug-fix branches

---

## Getting Started

### Prerequisites

- **Java 21 LTS** (`JAVA_HOME` configured)
- **Docker & Docker Compose** (required to run `./mvnw clean verify` / `.\mvnw.cmd clean verify` via Testcontainers PostgreSQL 16, as well as local PostgreSQL 16)
- Maven is **not** required globally — use the included Maven Wrapper (`./mvnw` or `.\mvnw.cmd`).

### 1. Start Local Stack with Docker Compose

```bash
docker compose up -d --build
docker compose ps
```

Default local services:
- `postgres` (PostgreSQL 16 on `127.0.0.1:5432`, auto-creates isolated DBs: `payflow_identity`, `payflow_ledger`, `payflow_payment`, `payflow_merchant`, `payflow_webhook`)
- `identity-kyc-service` (`127.0.0.1:8081`)
- `wallet-ledger-service` (`127.0.0.1:8082`)
- `payment-service` (`127.0.0.1:8083`)
- `merchant-service` (`127.0.0.1:8084`)
- `notification-webhook-service` (`127.0.0.1:8085`)
- `api-gateway` (`127.0.0.1:8080` — single entry point)

Default local credentials (override via environment variables as needed):

| Variable | Default |
| :--- | :--- |
| `POSTGRES_DB` | `payflow_identity` |
| `POSTGRES_USER` | `payflow` |
| `POSTGRES_PASSWORD` | `payflow_dev_secret` *(local dev only)* |
| `POSTGRES_PORT` | `5432` |

To stop services (keeping persisted data):

```bash
docker compose down
```

> **Note (Existing Local Volumes):** PostgreSQL runs `docker/postgres/init-databases.sql` only when initializing an empty data directory. If you already had a `payflow_postgres_data` volume from before the microservices restructure, recreate it (`docker compose down -v` — deletes local dev data) or create the 4 additional databases (`payflow_ledger`, `payflow_payment`, `payflow_merchant`, `payflow_webhook`) manually.

### 2. Build & Verify (All Modules)

```bash
# macOS / Linux / Git Bash
./mvnw clean verify

# Windows PowerShell
.\mvnw.cmd clean verify
```

### 3. Run Individual Services Locally

Start `identity-db` first (`docker compose up -d identity-db`), then run each service:

```bash
# Identity & KYC service (port 8081)
./mvnw -pl services/identity-kyc-service spring-boot:run

# API Gateway (port 8080)
./mvnw -pl services/api-gateway spring-boot:run

# Windows PowerShell
.\mvnw.cmd -pl services/identity-kyc-service spring-boot:run
.\mvnw.cmd -pl services/api-gateway spring-boot:run
```

### 4. Verify Health Endpoints

```bash
# API Gateway health
curl http://localhost:8080/actuator/health

# Identity & KYC service health
curl http://localhost:8081/actuator/health
```

- Default `dev` profile (`show-details: always`, `probes.enabled: true`) returns `status: "UP"` along with `groups` (`liveness`, `readiness`) and `components`.
- `prod` profile (`show-details: never`) returns `{"status":"UP","groups":["liveness","readiness"]}`.

### 5. Build Service Docker Images

Each service has its own multi-stage non-root `Dockerfile` (`payflow` UID/GID `10001:10001`):

```bash
docker build -f services/api-gateway/Dockerfile -t payflow-api-gateway:local .
docker build -f services/identity-kyc-service/Dockerfile -t payflow-identity-kyc-service:local .
```

Verify runtime users are non-root:

```bash
docker run --rm --entrypoint id payflow-api-gateway:local
docker run --rm --entrypoint id payflow-identity-kyc-service:local
```

---

## CI Pipeline

`.github/workflows/ci.yml` runs automatically on pushes and pull requests targeting `develop` and `main`:

1. **Build & Verify (`JDK 21`)** — Runs `./mvnw -B verify` across all Maven modules (`payflow-common`, `api-gateway`, `identity-kyc-service`), uploading Surefire/Failsafe reports on failure.
2. **Docker Image Build & Non-Root Check** — Matrix builds all 6 service Dockerfiles (`api-gateway`, `identity-kyc-service`, `wallet-ledger-service`, `payment-service`, `merchant-service`, `notification-webhook-service`), confirming runtime UID `!= 0`.
