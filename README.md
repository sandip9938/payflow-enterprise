# FinTech – PayFlow Enterprise

> **Status:** **Issue #2** PostgreSQL, Spring Data JPA, Flyway, and Testcontainers base implemented (under review)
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
- [Development Roadmap & GitHub Backlog](docs/roadmap.md) — 7 Milestones, strict 16-step Git workflow, labels, and all 30 issues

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

# Production profile example
SPRING_PROFILES_ACTIVE=prod ./mvnw spring-boot:run

# Windows PowerShell (prod profile)
$env:SPRING_PROFILES_ACTIVE="prod"; .\mvnw.cmd spring-boot:run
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
