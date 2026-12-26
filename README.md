# FinTech – PayFlow Enterprise

> **Status:** **Issue #6** Spring Security 6 JWT utility, BCrypt(12), and deny-by-default filter chain implemented (under review)
> **Architecture:** Modular Monolith · Double-Entry Ledger · Transactional Outbox  
> **Stack:** Java 21 · Spring Boot 3.4 · Spring Security 6 · Spring Data JPA · PostgreSQL 16 · Flyway · Maven · Docker · Angular 18+ (Milestone 7)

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

### 1. Start Local PostgreSQL 16

```bash
docker compose up -d
docker compose ps
```

Default local credentials (override via environment variables as needed):

| Variable | Default |
| :--- | :--- |
| `POSTGRES_DB` | `payflow` |
| `POSTGRES_USER` | `payflow` |
| `POSTGRES_PASSWORD` | `payflow_dev_secret` *(local dev only)* |
| `POSTGRES_PORT` | `5432` |

To stop PostgreSQL (keeping persisted data):

```bash
docker compose down
```

### 2. Build & Verify

```bash
# macOS / Linux / Git Bash
./mvnw clean verify

# Windows PowerShell
.\mvnw.cmd clean verify
```

### 3. Run the Application

The default profile is `dev`. Override it with `SPRING_PROFILES_ACTIVE` (`dev`, `test`, or `prod`):

```bash
# Default (dev profile)
./mvnw spring-boot:run

# Windows PowerShell
.\mvnw.cmd spring-boot:run

# Production profile example (JWT_SECRET must be a Base64-encoded >= 256-bit key, e.g. generated with `openssl rand -base64 32`)
SPRING_PROFILES_ACTIVE=prod JWT_SECRET="<base64-encoded-256-bit-secret>" ./mvnw spring-boot:run

# Windows PowerShell (prod profile)
$env:SPRING_PROFILES_ACTIVE="prod"; $env:JWT_SECRET="<base64-encoded-256-bit-secret>"; .\mvnw.cmd spring-boot:run
```

### 4. Verify Health Endpoint

Actuator exposes only `health` and `info` (`prod` hides sensitive health details):

```bash
curl http://localhost:8080/actuator/health
```

- Default `dev` profile (`show-details: always`, `probes.enabled: true`) returns `status: "UP"` along with `groups` (`liveness`, `readiness`) and `components`.
- `prod` profile (`show-details: never`) returns:

```json
{"status":"UP","groups":["liveness","readiness"]}
```

Probe endpoints are also available at `/actuator/health/liveness` and `/actuator/health/readiness`.

### 5. Build & Run with Docker

The multi-stage image (`docker/Dockerfile`) compiles with Eclipse Temurin JDK 21, extracts Spring Boot layers, and runs on Eclipse Temurin JRE 21 as non-root user `payflow` (`10001:10001`) with a built-in readiness `HEALTHCHECK`:

```bash
docker build -f docker/Dockerfile -t payflow-enterprise:local .
```

Run the container against the local Docker Compose PostgreSQL 16 instance (`payflow_dev_secret` below is strictly the local Compose default — never use it in real production environments, and always supply a freshly generated `JWT_SECRET` via `openssl rand -base64 32` rather than any dev/test default):

```bash
# macOS / Windows (Docker Desktop — host.docker.internal resolves automatically)
docker run --rm -p 8080:8080 \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e DB_URL=jdbc:postgresql://host.docker.internal:5432/payflow \
  -e DB_USERNAME=payflow \
  -e DB_PASSWORD=payflow_dev_secret \
  -e JWT_SECRET="<base64-encoded-256-bit-secret>" \
  payflow-enterprise:local
```

On native Linux Docker Engine, `host.docker.internal` does not resolve by default and `docker-compose.yml` binds host port `5432` to `127.0.0.1`. Attach the container directly to the Compose network instead (find the exact name with `docker network ls`, typically `<project-dir>_default`):

```bash
# Linux (attach to the Compose network)
docker run --rm -p 8080:8080 \
  --network payflow-enterprise_default \
  -e SPRING_PROFILES_ACTIVE=prod \
  -e DB_URL=jdbc:postgresql://payflow-postgres:5432/payflow \
  -e DB_USERNAME=payflow \
  -e DB_PASSWORD=payflow_dev_secret \
  -e JWT_SECRET="<base64-encoded-256-bit-secret>" \
  payflow-enterprise:local
```

Verify the runtime user is non-root:

```bash
docker run --rm --entrypoint id payflow-enterprise:local
# uid=10001(payflow) gid=10001(payflow) groups=10001(payflow)
```

---

## CI Pipeline

`.github/workflows/ci.yml` runs automatically on pushes and pull requests targeting `develop` and `main`:

1. **Build & Verify (`JDK 21`)** — Checks out the repo, sets up Eclipse Temurin JDK 21 with Maven caching, runs `./mvnw -B verify` (unit tests + Testcontainers PostgreSQL 16 integration tests), and uploads Surefire/Failsafe reports on failure.
2. **Docker Image Build & Non-Root Check** — Builds `docker/Dockerfile` and verifies that the container runtime UID is non-root (`!= 0`).
