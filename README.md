# FinTech – PayFlow Enterprise

> **Status:** Full-Stack **v1.1.0** feature-complete (Milestones 1–7, Backend `#1`–`#27` + Angular Dark/Light UI `#28`–`#30`, `#37`–`#41`)
> **Architecture:** Multi-Module Maven Microservices · Database-per-Service · Immutable Double-Entry Ledger · Transactional Outbox · Standalone Angular 19 SPA
> **Stack:** Java 21 · Spring Boot 3.4 · Spring Cloud Gateway 2024.0 · Spring Security 6 · Spring Data JPA · SpringDoc OpenAPI 3 · PostgreSQL 16 · Flyway · Angular 19 (18+) · Nginx · Docker · Testcontainers · Vitest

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
| `frontend` | `4200` | — | — | Angular 19 Dark/Light SPA (Website mode, Wallet Dashboard, Transfers, Payments/Ledger, KYC, Merchant Console, Admin/Auditor Ops) served by non-root Nginx (`:8080`) proxying `/api` & `/actuator` | Implemented |

---

## Documentation

- [Architecture & Engineering Blueprint](docs/architecture.md) — Business analysis, ADRs, Mermaid diagrams, PostgreSQL schema, API catalog
- [Development Roadmap & GitHub Backlog](docs/roadmap.md) — Milestones, Git workflow, labels, and issues
- [REST API Examples (`docs/api-examples.http`)](docs/api-examples.http) — Executable HTTP requests for all implemented flows
- [System Design & Interview Guide (`docs/interview-guide.md`)](docs/interview-guide.md) — Deep dives, concurrency/idempotency proofs, and trade-offs
- [5-Minute Demo Walkthrough (`docs/demo-script.md`)](docs/demo-script.md) — End-to-end live demo script for interviews & reviews

---

## Screenshots (`v1.1.0` — Live Containerized Stack)

| Landing Page (Dark — Obsidian Aurora) | Landing Page (Light — Porcelain Glass) |
| :---: | :---: |
| ![Landing Dark](docs/screenshots/landing-dark.png) | ![Landing Light](docs/screenshots/landing-light.png) |

| Wallet Dashboard & Cashflow (Dark) | Wallet Dashboard & Cashflow (Light) |
| :---: | :---: |
| ![Wallet Dashboard Dark](docs/screenshots/wallet-dashboard-dark.png) | ![Wallet Dashboard Light](docs/screenshots/wallet-dashboard-light.png) |

| Idempotent Send / Top-Up (Dark) | Idempotent Send / Top-Up (Light) |
| :---: | :---: |
| ![Transfers Dark](docs/screenshots/transfers-dark.png) | ![Transfers Light](docs/screenshots/transfers-light.png) |

| Merchant Console (Dark) | Merchant Console (Light) |
| :---: | :---: |
| ![Merchant Console Dark](docs/screenshots/merchant-console-dark.png) | ![Merchant Console Light](docs/screenshots/merchant-console-light.png) |

| Admin & Auditor Ops (Dark) | Admin & Auditor Ops (Light) |
| :---: | :---: |
| ![Admin Ops Dark](docs/screenshots/admin-ops-dark.png) | ![Admin Ops Light](docs/screenshots/admin-ops-light.png) |

| KYC & Tier Limits (Light) |
| :---: |
| ![KYC Light](docs/screenshots/kyc-light.png) |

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

### 2. Open the Web Portal & Run End-to-End Smoke Tests

- **Angular SPA (`frontend` via Nginx proxy):** `http://localhost:4200`
- **API Gateway Health (direct or proxied):** `http://localhost:4200/actuator/health`

```powershell
# Backend & OpenAPI smoke checks (:8080–:8085)
.\scripts\smoke-test.ps1

# Full-stack E2E flow via http://127.0.0.1:4200 Nginx proxy
.\scripts\e2e-smoke.ps1
```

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

## Verified Release Notes (`v1.1.0`)

- [x] Identity, JWT/refresh rotation, RBAC, and KYC tier limits (`#5`–`#9`)
- [x] Accounts, immutable double-entry ledger, row locking, and paginated statements (`#10`–`#13`)
- [x] Payments schema, PostgreSQL idempotency, deposits, P2P transfers, and concurrency ITs (`#14`–`#18`)
- [x] Merchants, hashed API keys, S2S basis-point checkout, refunds, and settlements (`#19`–`#22`)
- [x] Transactional Outbox, payment→merchant relay, HMAC-SHA256 webhooks, lease timeout, and SSRF guard (`#23`)
- [x] KYC rolling 24h daily caps, burst velocity alerts, and Admin/Auditor resolution API (`#24`)
- [x] Centralized immutable `audit_logs`, recursive secret masking, and read-only query API (`#25`)
- [x] Ledger reconciliation engine (`CURRENCY_IMBALANCE`, `JOURNAL_IMBALANCE`, `ACCOUNT_BALANCE_DRIFT`) & daily job (`#26`)
- [x] Shared SpringDoc OpenAPI 3 config (`bearerAuth` + `apiKeyAuth`), Docker Compose healthcheck ordering, smoke script, HTTP examples, and interview guide (`#27`)
- [x] Angular 19 Dark/Light shell, JWT refresh interceptor (`Subject` + `finalize` deadlock guard), RFC 7807 error banner, and CI job (`#28`)
- [x] Customer Wallet Overview (virtual card, 7-day cashflow chart, daily velocity guard) & idempotent Send/Top-Up UI (`#29`)
- [x] Admin & Auditor Ops Console (read-only RBAC, reconciliation runner, KYC queue, settlements, risk alerts, account freeze, audit logs) & OpenAPI Explorer modal (`#30`)
- [x] Modern Dark/Light marketing landing page (`Website` mode, Aurora Mesh hero, Bento grid, live gateway health probe) (`#37`)
- [x] Payments History (State Machine lifecycle modal), Ledger Statement (date/direction filters, CSV export) & KYC Upgrade UI (`#38`)
- [x] Merchant Console Part 1 (onboarding, KPI strip, S2S payments, `ROUND_HALF_EVEN` fee display, idempotent full/partial refund modal) (`#39`)
- [x] Merchant Console Part 2 (hashed API keys with one-time secret modal, HTTPS webhook registration, settlement payouts) (`#40`)
- [x] Non-root multi-stage Nginx `frontend/Dockerfile`, Compose integration, full-stack E2E smoke script, Dark/Light screenshots, and demo walkthrough (`#41`)

---

## Resume Bullets (Verified Implemented Features Only)

- Architected **PayFlow Enterprise**, a 7-container full-stack FinTech platform (6 Java 21 / Spring Boot 3.4 backend services — API Gateway, Identity/KYC, Wallet/Ledger, Payment, Merchant, Notification scaffold — plus an Angular 19 SPA served by non-root Nginx) with Flyway database-per-service migrations, PostgreSQL 16, and GitHub Actions CI.
- Engineered an **immutable double-entry ledger** (`NUMERIC(19, 4)` / `BigDecimal`, append-only repositories, microsecond intra-journal ordering) using deterministic ascending UUID `SELECT ... FOR UPDATE` row locking to prevent double-spends and AB/BA deadlocks, verified by multi-threaded Testcontainers concurrency tests.
- Implemented **PostgreSQL-backed API idempotency** (canonical SHA-256 request hashing, replay/reuse/expired conflict guards) across deposits, P2P fee-split transfers, merchant checkout, full/partial refunds via compensating journals, and settlement payouts with reversal-pending race protection.
- Built a **Transactional Outbox** (`Propagation.MANDATORY`, `FOR UPDATE SKIP LOCKED`, processing lease timeout) relaying payment events across services and dispatching **HMAC-SHA256 signed webhooks** with exponential backoff retries, dead-lettering (`FAILED_PERMANENT`), delivery audit logs, and SSRF guards blocking private/loopback/link-local hosts in production.
- Delivered **compliance & security controls**: HS256 JWT + rotating SHA-256 refresh tokens, BCrypt(12), hashed `X-API-Key` auth, rolling 24h KYC daily spend caps & burst velocity alerts, centralized read-only `audit_logs` with recursive secret masking (`AuditMetadataMasker`), and a scheduled/on-demand double-entry **ledger reconciliation engine**.

---

## Branching & CI

- `main` — Production releases only
- `develop` — Integration branch (PR-only)
- `feature/issue-XX-short-name` — Feature branches
- `.github/workflows/ci.yml` runs Maven `verify` (JDK 21 + Testcontainers PostgreSQL 16), `Frontend Build & Test (Angular)`, `Frontend Docker Build & Non-Root Check`, and matrix Docker builds verifying non-root runtime UID `!= 0` for all 6 backend service Dockerfiles.
