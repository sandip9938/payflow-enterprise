# FinTech – PayFlow Enterprise

> **Status:** Backend **v1.0.0** feature-complete (Milestones 1–6, Issues #1–#27)
> **Architecture:** Multi-Module Maven Microservices · Database-per-Service · Immutable Double-Entry Ledger · Transactional Outbox
> **Stack:** Java 21 · Spring Boot 3.4 · Spring Cloud Gateway 2024.0 · Spring Security 6 · Spring Data JPA · SpringDoc OpenAPI 3 · PostgreSQL 16 · Flyway · Maven · Docker · Testcontainers

---

## Overview

**PayFlow Enterprise** is a backend **Digital Wallet, Double-Entry Ledger, and Merchant Payment Orchestration Platform** built issue-by-issue using FinTech engineering practices:

- **Identity, Auth & KYC (`identity-kyc-service`):** BCrypt(12) password hashing, short-lived HS256 JWT access tokens (15 min), rotating SHA-256 hashed refresh tokens, RBAC (`ROLE_USER`, `ROLE_MERCHANT`, `ROLE_ADMIN`, `ROLE_AUDITOR`), KYC submission/tier limits (`TIER_0`–`TIER_2`, storing document type + last 4 chars only).
- **Accounts & Immutable Double-Entry Ledger (`wallet-ledger-service`):** Personal, merchant, and system wallets (`SYSTEM_CLEARING`, `SYSTEM_FEE_REVENUE`, `SYSTEM_SETTLEMENT`), `@Immutable` append-only `journal_transactions` and `ledger_entries` (`NUMERIC(19, 4)` + `BigDecimal`), deterministic ascending UUID `PESSIMISTIC_WRITE` row locking, microsecond-ordered statements, and scheduled/on-demand reconciliation.
- **Payments, Idempotency, Risk & Audit (`payment-service`):** PostgreSQL-backed `idempotency_keys` (canonical SHA-256 payload hashing, replay/reuse/expired guards), strict payment state machine, deposits, P2P transfers with fee routing, merchant checkout orchestration, full/partial refunds via compensating journals, rolling 24h KYC spend caps & burst velocity alerts, and centralized immutable `audit_logs` with recursive secret masking.
- **Merchants, API Keys, Settlements & Webhooks (`merchant-service`):** Merchant onboarding, SHA-256 hashed S2S `X-API-Key` auth (prefix lookup + constant-time verify + throttled `last_used_at`), basis-point checkout fees, idempotent settlement payouts with reversal guards, SSRF-protected webhook registration, and lease-safe HMAC-SHA256 `OutboxDispatcher` with exponential backoff & dead-lettering.

---

## Microservices Structure

| Module | Port | Database | Swagger UI | Responsibility | Status |
| :--- | :---: | :--- | :--- | :--- | :--- |
| `libs/payflow-common` | — | — | — | `BaseEntity`, `ClockConfig`, `CorrelationIdFilter`, `GlobalExceptionHandler` (RFC 7807), `PagedResponse`, `MoneyUtils`, `HashUtils`, `AuditMetadataMasker`, `OpenApiConfig` | Implemented |
| `services/api-gateway` | `8080` | — | — | Spring Cloud Gateway edge routing, `X-Correlation-Id` sanitization/propagation, Actuator probes | Implemented |
| `services/identity-kyc-service` | `8081` | `payflow_identity` | `http://localhost:8081/swagger-ui.html` | Auth, BCrypt(12), JWT, refresh tokens, RBAC, KYC workflow & limits | Implemented |
| `services/wallet-ledger-service` | `8082` | `payflow_ledger` | `http://localhost:8082/swagger-ui.html` | Accounts, double-entry ledger, statements, scheduled & on-demand reconciliation | Implemented |
| `services/payment-service` | `8083` | `payflow_payment` | `http://localhost:8083/swagger-ui.html` | Deposits, transfers, refunds, idempotency, risk alerts, central audit logs, outbox relay | Implemented |
| `services/merchant-service` | `8084` | `payflow_merchant` | `http://localhost:8084/swagger-ui.html` | Merchants, hashed API keys, S2S payments, settlements, webhooks, HMAC outbox dispatcher | Implemented |
| `services/notification-webhook-service` | `8085` | `payflow_webhook` | — | Service skeleton ready for future extraction of async webhook dispatch | Scaffolded |

---

## Documentation

- [Architecture & Engineering Blueprint](docs/architecture.md) — Business analysis, ADRs, Mermaid diagrams, PostgreSQL schema, API catalog
- [Development Roadmap & GitHub Backlog](docs/roadmap.md) — Milestones, Git workflow, labels, and issues
- [REST API Examples (`docs/api-examples.http`)](docs/api-examples.http) — Executable HTTP requests for all implemented flows
- [System Design & Interview Guide (`docs/interview-guide.md`)](docs/interview-guide.md) — Deep dives, concurrency/idempotency proofs, and trade-offs

---

## Quick Start (Full Stack via Docker Compose)

### Prerequisites
- **Docker & Docker Compose**
- **Java 21 LTS** (only needed to run Maven locally; Docker builds use Temurin JDK 21)

### 1. Start All Services & PostgreSQL 16

```bash
docker compose up -d --build
docker compose ps
```

`api-gateway` waits until all downstream services report healthy (`condition: service_healthy`). PostgreSQL 16 auto-initializes the 5 isolated databases (`payflow_identity`, `payflow_ledger`, `payflow_payment`, `payflow_merchant`, `payflow_webhook`) via `docker/postgres/init-databases.sql`.

### 2. Run the End-to-End Smoke Script

```powershell
# Windows PowerShell
.\scripts\smoke-test.ps1
```

Checks Actuator health probes (`:8080`–`:8084`), OpenAPI `/v3/api-docs` (`:8081`–`:8084`), user registration/login, authenticated account read, and `401` enforcement on `/api/v1/admin/reconciliation/run`.

### 3. Open Swagger UI (Authenticated Requests)

- `http://localhost:8081/swagger-ui.html` (`identity-kyc-service`)
- `http://localhost:8082/swagger-ui.html` (`wallet-ledger-service`)
- `http://localhost:8083/swagger-ui.html` (`payment-service`)
- `http://localhost:8084/swagger-ui.html` (`merchant-service`)

Click **Authorize** and supply either:
- **`bearerAuth`:** JWT access token from `POST /api/v1/auth/login`
- **`apiKeyAuth`:** Merchant `X-API-Key` (`pf_test_...`) from `POST /api/v1/merchants/me/api-keys`

### 4. Build & Verify Locally (Maven + Testcontainers)

```bash
# macOS / Linux / Git Bash
./mvnw clean verify

# Windows PowerShell
.\mvnw.cmd clean verify
```

### 5. Stop Services

```bash
docker compose down
```

*(Note: `docker compose down -v` resets local volumes if recreating the initial databases from scratch.)*

---

## Verified Release Checklist (`v1.0.0`)

- [x] Identity, JWT/refresh rotation, RBAC, and KYC tier limits (`#5`–`#9`)
- [x] Accounts, immutable double-entry ledger, row locking, and paginated statements (`#10`–`#13`)
- [x] Payments schema, PostgreSQL idempotency, deposits, P2P transfers, and concurrency ITs (`#14`–`#18`)
- [x] Merchants, hashed API keys, S2S basis-point checkout, refunds, and settlements (`#19`–`#22`)
- [x] Transactional Outbox, payment→merchant relay, HMAC-SHA256 webhooks, lease timeout, and SSRF guard (`#23`)
- [x] KYC rolling 24h daily caps, burst velocity alerts, and Admin/Auditor resolution API (`#24`)
- [x] Centralized immutable `audit_logs`, recursive secret masking, and read-only query API (`#25`)
- [x] Ledger reconciliation engine (`CURRENCY_IMBALANCE`, `JOURNAL_IMBALANCE`, `ACCOUNT_BALANCE_DRIFT`) & daily job (`#26`)
- [x] Shared SpringDoc OpenAPI 3 config (`bearerAuth` + `apiKeyAuth`), Docker Compose healthcheck ordering, smoke script, HTTP examples, and interview guide (`#27`)

---

## Resume Bullets (Verified Implemented Features Only)

- Architected **PayFlow Enterprise**, a 6-service Java 21 / Spring Boot 3.4 / PostgreSQL 16 FinTech backend (API Gateway, Identity/KYC, Wallet/Ledger, Payment, Merchant, Notification scaffold) with Flyway database-per-service migrations, non-root multi-stage Docker images, and GitHub Actions CI.
- Engineered an **immutable double-entry ledger** (`NUMERIC(19, 4)` / `BigDecimal`, append-only repositories, microsecond intra-journal ordering) using deterministic ascending UUID `SELECT ... FOR UPDATE` row locking to prevent double-spends and AB/BA deadlocks, verified by multi-threaded Testcontainers concurrency tests.
- Implemented **PostgreSQL-backed API idempotency** (canonical SHA-256 request hashing, replay/reuse/expired conflict guards) across deposits, P2P fee-split transfers, merchant checkout, full/partial refunds via compensating journals, and settlement payouts with reversal-pending race protection.
- Built a **Transactional Outbox** (`Propagation.MANDATORY`, `FOR UPDATE SKIP LOCKED`, processing lease timeout) relaying payment events across services and dispatching **HMAC-SHA256 signed webhooks** with exponential backoff retries, dead-lettering (`FAILED_PERMANENT`), delivery audit logs, and SSRF guards blocking private/loopback/link-local hosts in production.
- Delivered **compliance & security controls**: HS256 JWT + rotating SHA-256 refresh tokens, BCrypt(12), hashed `X-API-Key` auth, rolling 24h KYC daily spend caps & burst velocity alerts, centralized read-only `audit_logs` with recursive secret masking (`AuditMetadataMasker`), and a scheduled/on-demand double-entry **ledger reconciliation engine**.

---

## Branching & CI

- `main` — Production releases only
- `develop` — Integration branch (PR-only)
- `feature/issue-XX-short-name` — Feature branches
- `.github/workflows/ci.yml` runs Maven `verify` (JDK 21 + Testcontainers PostgreSQL 16) and matrix Docker builds verifying non-root runtime UID `!= 0` for all 6 service Dockerfiles.
