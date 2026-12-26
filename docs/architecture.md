# FinTech – PayFlow Enterprise: Architecture & Engineering Blueprint

> **Architecture Update (2026-12-26):** Restructured from Modular Monolith to a **Multi-Module Maven Microservices Architecture** (`libs/payflow-common`, `services/api-gateway`, `services/identity-kyc-service`, plus planned `wallet-ledger-service`, `payment-service`, `merchant-service`, and `notification-webhook-service`). See **ADR-Microservices Update** below; original ER/accounting/API/security designs remain valid per bounded context.

> **Document Scope:** Phases 1, 2, and 3 (Discovery, Technology & Architecture, Database & API Design)
> **Development Model:** Solo Java Backend Engineer (guided, issue-by-issue)
> **Architecture Style:** Multi-Module Maven Microservices (Database-per-Service, Transactional Outbox + Kafka planned for M5)
> **Primary Stack:** Java 21 · Spring Boot 3.4 · Spring Cloud Gateway 2024.0 · Spring Security 6 · Spring Data JPA · PostgreSQL 16 · Flyway · Maven · Docker

### ADR Update: Microservices Service Breakdown

| Module | Port | Own Database | Bounded Context / Why Grouped |
| :--- | :--- | :--- | :--- |
| `libs/payflow-common` | — | — | Shared technical library JAR (`BaseEntity`, `ClockConfig`, `CorrelationIdFilter`, `GlobalExceptionHandler`, `PayFlowException*`, `PagedResponse`, `MoneyUtils`). Zero business entities, zero DB. |
| `services/api-gateway` | `8080` | — | Spring Cloud Gateway edge router forwarding `/api/v1/**` to backend services and propagating sanitized `X-Correlation-Id`. |
| `services/identity-kyc-service` | `8081` | `payflow_identity` | Users, roles, refresh tokens, JWT issuance, KYC tiers & approval. (Implemented through Issue #7 auth lifecycle.) |
| `services/wallet-ledger-service` | `8082` | `payflow_ledger` | Accounts + immutable double-entry `journal_transactions` & `ledger_entries`. Kept in **one DB** so `SUM(DEBIT) == SUM(CREDIT)` and `FOR UPDATE` locks stay strictly ACID without 2PC. |
| `services/payment-service` | `8083` | `payflow_payment` | Payments, idempotency keys, state machine, risk alerts, audit logs, transactional outbox publisher (Kafka KRaft planned for M5). |
| `services/merchant-service` | `8084` | `payflow_merchant` | Merchant onboarding, hashed API keys, S2S checkout, webhook endpoint registry, settlement payouts. |
| `services/notification-webhook-service` | `8085` | `payflow_webhook` | Async event consumer delivering HMAC-SHA256 signed webhooks with exponential backoff and DLQ. |

---

## Phase 1: Project Discovery & Business Analysis

### 1.1 Project Vision & Business Problem

Most beginner payment projects implement money transfers with naive mutable math (`UPDATE accounts SET balance = balance - 100`). In real-world FinTech systems, that design fails catastrophically:

- **Lost audit trail:** You cannot prove *why* a balance changed or trace historical states.
- **Race conditions & double spending:** Two simultaneous withdrawals can both pass a balance check and drain an account below zero.
- **Duplicate charges on retries:** A dropped mobile network causes a client to retry `POST /transfers`, charging the customer twice.
- **Silent data corruption:** A crash between debiting Alice and crediting Bob creates or destroys money.
- **Unreliable merchant notifications:** Sending a webhook inside a DB transaction blocks connections; sending it after commit risks losing the event on process crash.

**PayFlow Enterprise** is an industry-grade **Digital Wallet, Double-Entry Ledger, and Merchant Payment Orchestration Platform**. It solves these real FinTech engineering challenges with strict ACID guarantees, immutable double-entry accounting, idempotent APIs, deterministic row locking, transactional outbox webhooks, risk velocity checks, and automated ledger reconciliation.

### 1.2 Target Users & Personas

| Persona | Role | Primary Goals |
| :--- | :--- | :--- |
| **Retail Customer** | `ROLE_USER` | Register, complete KYC, manage wallet, top up funds, send/receive P2P transfers, view statements, raise disputes |
| **Business / Merchant** | `ROLE_MERCHANT` | Accept wallet payments via API key, register webhook endpoints, inspect payment statuses, issue refunds, request settlement payouts |
| **Platform Operations / Admin** | `ROLE_ADMIN` | Verify KYC tiers, freeze/unfreeze accounts, review flagged risk alerts, process refunds/disputes, approve payouts, trigger reconciliation |
| **Compliance Auditor** | `ROLE_AUDITOR` | Read-only access to ledger entries, journal transactions, audit logs, and reconciliation reports (cannot mutate funds or state) |

### 1.3 Real-World Use Cases

1. **P2P Instant Wallet Transfer:** Alice sends ₹500 to Bob with an `Idempotency-Key`. Even if her app retries 3 times on slow 4G, Bob receives ₹500 exactly once and Alice is debited exactly once.
2. **Wallet Top-Up (Simulated External Funding):** User funds their wallet from an external clearing account (`SYSTEM_CLEARING` → `USER_WALLET`), leaving a balanced double-entry trail.
3. **Merchant Checkout Payment:** E-commerce backend calls PayFlow with its merchant API key (`X-API-Key`) to collect ₹1,200 from a customer wallet (minus ₹12 platform fee to `SYSTEM_FEE_REVENUE`).
4. **Reliable Webhook Delivery:** When a merchant payment succeeds or fails, PayFlow writes an `outbox_events` row in the *same DB transaction*. A background dispatcher delivers an HMAC-SHA256-signed HTTP POST webhook with exponential backoff retries.
5. **Refund & Reversal Workflow:** Merchant or Admin refunds a settled payment by creating a **new compensating journal transaction** (never deleting or updating historical ledger rows!).
6. **KYC-Tiered Limits & Risk Monitoring:** Unverified (`TIER_0`) users have low limits; verified (`TIER_1` / `TIER_2`) users unlock higher limits. Rapid burst transfers trigger a `risk_alerts` record for Admin review.
7. **Daily Ledger Reconciliation:** Automated job proves mathematically that `SUM(DEBIT) == SUM(CREDIT)` globally and that every account's cached balance equals the exact net sum of its immutable ledger entries.

### 1.4 Functional Requirements (FR)

- **FR-01 Identity & Auth:** Registration, login, BCrypt password hashing, short-lived JWT access tokens, rotating hashed refresh tokens, logout/revocation, RBAC.
- **FR-02 KYC & Tiers:** Submit KYC details, Admin approve/reject, automatic transaction limit enforcement by tier (`TIER_0`, `TIER_1`, `TIER_2`).
- **FR-03 Wallet Accounts:** Auto-provision personal wallet on registration; merchant wallet on merchant onboarding; system accounts (`SYSTEM_CLEARING`, `SYSTEM_FEE_REVENUE`, `SYSTEM_SETTLEMENT`); account statuses (`ACTIVE`, `FROZEN`, `CLOSED`).
- **FR-04 Double-Entry Ledger:** Immutable `journal_transactions` and `ledger_entries`; every movement has balanced debits and credits; no `UPDATE`/`DELETE` on ledger tables.
- **FR-05 Transfers & Top-Ups:** P2P transfer, simulated wallet deposit, fee calculation, self-transfer rejection, currency match enforcement, deterministic row locking.
- **FR-06 Idempotency:** Mandatory `Idempotency-Key` header on money-moving endpoints; request payload hash validation; replay cached response on duplicate retry; `409 Conflict` if same key is reused with a different payload.
- **FR-07 Merchant Platform:** Merchant onboarding, hashed API keys with prefix lookup & revocation, merchant checkout payment initiation, webhook endpoint registration with signing secret.
- **FR-08 Refunds & Reversals:** Full or partial refunds creating reversing double-entry records linked to the original payment; prevents over-refunding (`sum(refunds) <= original_amount`).
- **FR-09 Settlements & Payouts:** Merchants request payout from their merchant wallet to an external bank reference; funds move into `SYSTEM_SETTLEMENT` on approval.
- **FR-10 Risk & Velocity Rules:** Per-transaction cap, daily spend cap, rapid transfer frequency detection, automatic flagging and optional account freeze.
- **FR-11 Transactional Outbox & Webhooks:** Guaranteed event recording, background dispatcher with retries & dead-letter status (`FAILED_PERMANENT`), HMAC-SHA256 signatures.
- **FR-12 Audit & Reconciliation:** Immutable audit log of sensitive operations; on-demand and scheduled ledger integrity check endpoint for Admin/Auditor.
- **FR-13 Reporting & Search:** Paginated transaction/ledger history with date range, status, and type filters; CSV statement export (optional polish).

### 1.5 Non-Functional Requirements (NFR)

| Category | Requirement | Target / Strategy |
| :--- | :--- | :--- |
| **Correctness & Consistency** | Zero lost updates, zero double spending, zero unbalanced journals | Strict ACID transactions + `PESSIMISTIC_WRITE` ordered locking + DB `CHECK` constraints |
| **Precision** | Exact decimal arithmetic | PostgreSQL `NUMERIC(19, 4)` + Java `BigDecimal` (never `float`/`double`) |
| **Security** | OWASP API Top 10 hygiene | BCrypt(12), short-lived JWT (15 min), hashed refresh tokens & API keys, RBAC, HMAC webhooks, no PII in logs, strict input validation |
| **Idempotency** | Safe network retries | PostgreSQL-backed `idempotency_keys` with unique `(actor_id, idempotency_key)` |
| **Auditability** | Financial traceability | Immutable `ledger_entries` + `audit_logs` + `correlationId` in logs & headers |
| **Maintainability** | Clear modular boundaries | Modular monolith, constructor injection, DTO records, no `@Data` on JPA entities |
| **Observability** | Fast debugging & ops health | Structured JSON logs with MDC (`correlationId`, `userId`), Actuator health/readiness/metrics |
| **Testability** | Real DB proof for SQL & locking | JUnit 5 + Mockito + Spring Boot Test + Testcontainers PostgreSQL 16 |
| **Performance** | Predictable query latency | Composite indexes on `(account_id, created_at DESC)`, cursor/page limits, HikariCP tuning, zero N+1 queries |

### 1.6 Complete Feature Scope (MVP vs Post-MVP)

- **v1 Core Backend (MVP — Milestones 1 to 6):** All FR-01 through FR-12, OpenAPI docs, Docker Compose, GitHub Actions CI, Testcontainers concurrency & integration test suite.
- **v1.1 Web Console (Milestone 7 — Angular):** Customer Wallet UI, Merchant Console (payments, API keys, webhooks), Admin Review Portal (KYC, risk alerts, reconciliation).
- **Future Extensions (Documented Only — Do NOT Build in v1):** Multi-currency FX conversion engine, Kafka event streaming for high-throughput analytics, Redis distributed rate limiting, real payment gateway adapter (Stripe/Razorpay sandbox).

---

## Phase 2: Technology Selection & Architecture

### 2.1 Technology Stack & Architecture Decision Records (ADRs)

| Layer | Choice | Why Chosen | What We Rejected (and Why) |
| :--- | :--- | :--- | :--- |
| **Language** | Java 21 LTS | Records, pattern matching, sealed types, modern GC, long-term enterprise standard | Older Java 8/11 lacks records & modern ergonomics |
| **Framework** | Spring Boot 3.4.x | Mature ecosystem, RFC 7807 `ProblemDetail`, Actuator, Spring Security 6 | Micronaut/Quarkus — smaller enterprise hiring footprint for target role |
| **Architecture** | **Modular Monolith** | Single ACID transaction spans `payment` + `account` + `ledger` + `outbox`; low ops overhead for a solo dev | **Microservices** — premature complexity (2PC/Sagas, service discovery, distributed tracing) without team/scale need |
| **Database** | PostgreSQL 16 | Rock-solid ACID, `SELECT ... FOR UPDATE`, `NUMERIC(19,4)`, partial indexes, JSONB, `CHECK` constraints | MySQL (weaker constraints/CTE tooling) or MongoDB (poor fit for relational double-entry ledgers) |
| **Migrations** | Flyway | Versioned, repeatable SQL migrations committed in Git; `ddl-auto: validate` | Hibernate `ddl-auto: update` (unsafe in production, no rollback/audit history) |
| **Async Events** | **PostgreSQL Transactional Outbox** | Atomic with DB writes, zero extra infrastructure, guaranteed at-least-once delivery | **Kafka / RabbitMQ** — unjustified operational overhead for v1 webhook/notification volume |
| **Caching / State** | PostgreSQL first (no Redis in v1) | Idempotency & token revocation need strong consistency, not volatile cache | **Redis** — adds cache invalidation & infra complexity before load tests justify it |
| **Search** | Indexed PostgreSQL queries | Composite indexes handle millions of ledger rows cleanly | **Elasticsearch** — unnecessary syncing complexity in v1 |
| **Auth** | Stateless JWT + DB-backed Refresh Tokens | Fast API auth + instant revocation/rotation capability | Session-only cookies (harder for Merchant API/mobile clients) |
| **DTO Style** | Java 21 `record`s, **no Lombok** | Explicit code helps solo developer master Java/JPA traps (`equals`/`hashCode`, lazy loading) | Lombok `@Data` on JPA entities (causes silent bugs in Hibernate) |
| **Testing** | JUnit 5, Mockito, Testcontainers (PG 16) | Verifies real SQL constraints, Flyway migrations, and concurrent row locks | H2 in-memory DB (diverges from PostgreSQL locking & JSONB/constraint behavior) |
| **API Docs** | SpringDoc OpenAPI 3 (Swagger UI) | Auto-generated interactive docs directly from controllers/records | Hand-maintained Postman collections that drift from code |
| **Frontend** | Angular 18+ (Milestone 7) | Strongly typed enterprise SPA matching Java/Spring ecosystem | Adding frontend too early slows backend architecture mastery |
| **CI/CD & Runtime** | GitHub Actions + Docker + Compose | Automated build/test on every PR; reproducible local & container runtime | Manual "works on my machine" setups |

### 2.2 System Architecture Diagram

```mermaid
flowchart TD
    subgraph Clients["Clients"]
        UI["Angular Web Portal (Milestone 7)"]
        MOB["Customer / Mobile Client"]
        MBE["Merchant Backend Server"]
    end

    subgraph Edge["API & Cross-Cutting Layer"]
        FLT["CorrelationId + Request Logging Filter"]
        SEC["Spring Security 6 (JWT & API Key Auth)"]
        EXC["Global Exception Handler (RFC 7807)"]
    end

    subgraph App["PayFlow Enterprise (Spring Boot 3.4 Modular Monolith)"]
        ID["identity"]
        KYC["kyc"]
        ACC["account"]
        PAY["payment"]
        LDG["ledger"]
        MER["merchant"]
        RSK["risk"]
        OBX["outbox"]
        AUD["audit"]
        SCH["Scheduled Workers (Outbox Dispatcher & Reconciliation)"]
    end

    subgraph Data["Persistence & Observability"]
        PG["PostgreSQL 16 (ACID + Flyway)"]
        ACT["Actuator Health & Metrics"]
        WH["External Merchant Webhook URLs"]
    end

    UI --> FLT
    MOB --> FLT
    MBE --> FLT
    FLT --> SEC --> EXC
    EXC --> ID & KYC & PAY & MER & ACC & AUD
    PAY --> RSK
    PAY --> ACC
    PAY --> LDG
    PAY --> OBX
    PAY --> AUD
    SCH --> OBX
    SCH --> LDG
    OBX --> WH
    ID & KYC & ACC & PAY & LDG & MER & RSK & OBX & AUD --> PG
    App --> ACT
```

### 2.3 Component Architecture (Inside the Modular Monolith)

```mermaid
flowchart LR
    CTRL["REST Controller (@Valid DTO Records)"]
    SVC["Application Service (@Transactional)"]
    DOM["Domain Model / State Machine / Rules"]
    REPO["Spring Data JPA Repository"]
    MAP["Explicit Mapper (Entity <-> Record)"]

    CTRL --> MAP
    CTRL --> SVC
    SVC --> DOM
    SVC --> REPO
    SVC --> MAP
```

**Dependency Rule Between Modules:**
- Controllers depend only on their module's service interface/class and DTOs.
- `payment` orchestrates `account`, `ledger`, `risk`, `outbox`, and `audit` inside a single DB transaction.
- `ledger` has **zero** dependency on `payment` or `merchant` (keeps the accounting core pure and reusable).
- `common` holds shared technical infrastructure only (no business entities).

### 2.4 Critical Flow: Idempotent P2P Transfer + Outbox Sequence

```mermaid
sequenceDiagram
    actor Alice as Alice Client
    participant API as PaymentController
    participant IDM as IdempotencyService
    participant RSK as RiskService
    participant ACC as AccountLockService
    participant LDG as LedgerService
    participant OBX as OutboxService
    participant DB as PostgreSQL 16

    Alice->>API: POST /api/v1/transfers (Idempotency-Key: k1)
    API->>IDM: Check (aliceId, k1, sha256(body))
    IDM->>DB: INSERT idempotency_keys (status=IN_PROGRESS)
    alt Duplicate key already COMPLETED (same hash)
        DB-->>IDM: Existing record
        IDM-->>Alice: Return cached response (200/201)
    else Duplicate key with different hash
        IDM-->>Alice: 409 Conflict (IDEMPOTENCY_KEY_REUSED)
    else New request
        API->>RSK: Validate KYC tier, daily & per-tx limits
        API->>ACC: Lock Alice & Bob rows ORDER BY account_id ASC (FOR UPDATE)
        ACC->>DB: SELECT ... FROM accounts WHERE id IN (?,?) ORDER BY id FOR UPDATE
        Note over ACC,DB: Deterministic lock order prevents AB/BA deadlocks!
        ACC-->>API: Locked accounts (verify ACTIVE, currency, sufficient balance)
        API->>LDG: Create JournalTransaction + balanced Debit/Credit entries
        LDG->>DB: INSERT journal_transactions & ledger_entries
        ACC->>DB: UPDATE accounts SET balance = ..., version = version + 1
        API->>OBX: Append TRANSFER_COMPLETED event (same TX)
        OBX->>DB: INSERT outbox_events (status=PENDING)
        API->>IDM: Mark idempotency_keys COMPLETED with response JSON
        DB-->>API: COMMIT (Atomic!)
        API-->>Alice: 201 Created (TransferResponse)
    end
```

### 2.5 Payment Lifecycle State Machine

```mermaid
stateDiagram-v2
    [*] --> INITIATED: Request accepted
    INITIATED --> PENDING: Risk & validation passed
    INITIATED --> FAILED: Validation / risk block
    PENDING --> PROCESSING: Accounts locked
    PROCESSING --> SUCCEEDED: Journal posted & balance updated
    PROCESSING --> FAILED: Insufficient funds / DB rule error
    SUCCEEDED --> PARTIALLY_REFUNDED: Partial refund journal posted
    SUCCEEDED --> REFUNDED: Full refund journal posted
    PARTIALLY_REFUNDED --> PARTIALLY_REFUNDED: Additional partial refund
    PARTIALLY_REFUNDED --> REFUNDED: Remaining amount refunded
    SUCCEEDED --> REVERSED: Admin/system reversal journal posted
    FAILED --> [*]
    REFUNDED --> [*]
    REVERSED --> [*]
```

*Invalid transitions (e.g., `FAILED → SUCCEEDED` or `REFUNDED → PROCESSING`) throw an `InvalidStateTransitionException` (`409 Conflict`).*

### 2.6 Modular Monolith Folder Structure

```text
payflow-enterprise/
├── .github/workflows/ci.yml
├── docker/
│   └── Dockerfile
├── docs/
│   ├── architecture.md
│   └── api-examples.http
├── docker-compose.yml
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/payflow/
    │   │   ├── PayFlowApplication.java
    │   │   ├── common/
    │   │   │   ├── config/          # SecurityConfig, OpenApiConfig, JacksonConfig, ClockConfig
    │   │   │   ├── exception/       # Domain exceptions + GlobalExceptionHandler (ProblemDetail)
    │   │   │   ├── web/             # CorrelationIdFilter, RequestLoggingFilter, PagedResponse
    │   │   │   ├── persistence/     # BaseEntity (createdAt, updatedAt)
    │   │   │   └── util/            # MoneyUtils, HashUtils
    │   │   ├── identity/            # api/, service/, domain/, repository/, security/
    │   │   ├── kyc/                 # api/, service/, domain/, repository/
    │   │   ├── account/             # api/, service/, domain/, repository/
    │   │   ├── ledger/              # api/, service/, domain/, repository/
    │   │   ├── payment/             # api/, service/, domain/, repository/
    │   │   ├── merchant/            # api/, service/, domain/, repository/
    │   │   ├── risk/                # api/, service/, domain/, repository/
    │   │   ├── outbox/              # domain/, repository/, service/, worker/
    │   │   └── audit/               # api/, service/, domain/, repository/
    │   └── resources/
    │       ├── application.yml
    │       ├── application-dev.yml
    │       ├── application-test.yml
    │       ├── application-prod.yml
    │       └── db/migration/        # Flyway V1__ ... V8__
    └── test/
        └── java/com/payflow/
            ├── support/             # AbstractIntegrationTest (Testcontainers PG 16)
            ├── identity/
            ├── ledger/
            ├── payment/             # Includes concurrency & idempotency ITs!
            └── outbox/
```

### 2.7 Exception Handling, Logging & Security Strategy

#### Exception Handling (RFC 7807 `ProblemDetail`)
Every API error returns consistent `application/problem+json` with a machine-readable `errorCode` and `correlationId`:

```json
{
  "type": "https://api.payflow.dev/errors/insufficient-funds",
  "title": "Insufficient Funds",
  "status": 422,
  "detail": "Account balance is insufficient to cover amount plus fee.",
  "instance": "/api/v1/transfers",
  "errorCode": "INSUFFICIENT_FUNDS",
  "correlationId": "9f2a1d8c-4c31-4b88-90b5-1a2b3c4d5e6f",
  "timestamp": "2026-12-24T10:00:00Z"
}
```

Standard mappings:
- `400 Bad Request` — Bean Validation / malformed JSON (`fieldErrors` extension included)
- `401 Unauthorized` — Missing/expired/invalid JWT or API key
- `403 Forbidden` — Authenticated but insufficient role/ownership
- `404 Not Found` — Resource does not exist (avoid leaking cross-user existence where sensitive)
- `409 Conflict` — Duplicate email, idempotency hash mismatch, illegal state transition, optimistic lock conflict
- `422 Unprocessable Entity` — Business rule failure (insufficient funds, KYC limit exceeded, frozen account, currency mismatch)
- `500 Internal Server Error` — Safe generic message only (stack trace logged server-side, never exposed!)

#### Structured Logging Strategy
- Logback JSON layout in `prod`, readable colored pattern in `dev`.
- `CorrelationIdFilter` reads/generates `X-Correlation-Id`, injects into SLF4J MDC, and echoes it in the HTTP response header.
- **PII / Secret Masking Rule:** NEVER log passwords, JWTs, refresh tokens, API keys, webhook secrets, raw PAN/ID numbers, or full Authorization headers.
- Log meaningful business transitions (`payment_id`, `journal_id`, `status_from`, `status_to`, `duration_ms`).

#### Security Strategy
- **Passwords:** `BCryptPasswordEncoder` (strength 12).
- **Access Tokens:** Short-lived JWT (15 min) signed with HS256 (≥256-bit secret via env var) or RS256. Claims: `sub` (user UUID), `roles`, `iat`, `exp`, `jti`.
- **Refresh Tokens:** Cryptographically random opaque tokens stored **SHA-256 hashed** in `refresh_tokens`; rotated on every refresh; replay of a revoked token invalidates the entire token family.
- **Merchant API Keys:** Format `pf_live_<prefix>_<secret>` (or `pf_test_...`). Store only `key_prefix` + `SHA-256(full_key)` in DB; show plaintext secret **once** at creation.
- **Webhook Signatures:** `X-PayFlow-Signature: t=<unix>,v1=<hmac_sha256(t + "." + payload, endpoint_secret)>` to prevent spoofing and replay attacks.
- **Authorization:** Deny-by-default `SecurityFilterChain`, `@EnableMethodSecurity`, explicit ownership checks inside services (`account.ownerId == currentUserId` unless `ADMIN`/`AUDITOR`).
- **CORS & Headers:** Strict configurable CORS origins, CSRF disabled only for stateless bearer APIs, security response headers enabled.

---

## Phase 3: Database & API Design

### 3.1 Accounting Convention (Double-Entry Wallet Model)

From **PayFlow's perspective as the ledger custodian**:
- Customer & Merchant wallet accounts are **Liability** accounts (`CREDIT` increases balance, `DEBIT` decreases balance).
- `SYSTEM_CLEARING` represents external bank inflows/outflows.
- `SYSTEM_FEE_REVENUE` represents platform fee income (`CREDIT` increases revenue).
- `SYSTEM_SETTLEMENT` tracks merchant payouts in transit to external banks.

**Examples (always `SUM(DEBIT) == SUM(CREDIT)`):**
1. **Top-Up ₹500 to Alice:** `DEBIT SYSTEM_CLEARING ₹500` · `CREDIT Alice Wallet ₹500`
2. **P2P Transfer ₹100 Alice → Bob (₹2 fee paid by sender):** `DEBIT Alice ₹102` · `CREDIT Bob ₹100` · `CREDIT SYSTEM_FEE_REVENUE ₹2`
3. **Full Refund of ₹100 payment:** `DEBIT Merchant ₹100` · `CREDIT Alice ₹100` *(new compensating journal linked via `original_journal_id`)*

### 3.2 Database ER Diagram

```mermaid
erDiagram
    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : grants
    USERS ||--o{ REFRESH_TOKENS : owns
    USERS ||--o| KYC_PROFILES : submits
    USERS ||--o{ ACCOUNTS : owns
    USERS ||--o{ MERCHANTS : manages
    MERCHANTS ||--o{ MERCHANT_API_KEYS : issues
    MERCHANTS ||--o{ WEBHOOK_ENDPOINTS : registers
    MERCHANTS ||--o{ SETTLEMENT_PAYOUTS : requests
    ACCOUNTS ||--o{ LEDGER_ENTRIES : records
    JOURNAL_TRANSACTIONS ||--|{ LEDGER_ENTRIES : contains
    JOURNAL_TRANSACTIONS ||--o| PAYMENTS : posts
    ACCOUNTS ||--o{ PAYMENTS : source_or_dest
    USERS ||--o{ IDEMPOTENCY_KEYS : scopes
    PAYMENTS ||--o{ RISK_ALERTS : triggers
    OUTBOX_EVENTS ||--o{ WEBHOOK_DELIVERIES : dispatches
    WEBHOOK_ENDPOINTS ||--o{ WEBHOOK_DELIVERIES : receives
    USERS ||--o{ AUDIT_LOGS : performs
```

### 3.3 PostgreSQL 16 Schema (18 Core Tables)

*All monetary amounts use `NUMERIC(19, 4)`. All timestamps use `TIMESTAMPTZ` (UTC). All PKs use `UUID`.*

| Table | Key Columns & Constraints | Purpose & Indexes |
| :--- | :--- | :--- |
| `users` | `id PK`, `email UNIQUE NOT NULL`, `password_hash NOT NULL`, `full_name`, `status` (`ACTIVE`/`SUSPENDED`), `created_at`, `updated_at` | Core user identity. Index on `email`. |
| `roles` | `id PK`, `name UNIQUE` (`ROLE_USER`, `ROLE_MERCHANT`, `ROLE_ADMIN`, `ROLE_AUDITOR`) | Static role catalog. |
| `user_roles` | `(user_id FK, role_id FK) PK` | Normalized M:N user-role mapping. |
| `refresh_tokens` | `id PK`, `user_id FK`, `family_id UUID`, `token_hash UNIQUE`, `expires_at`, `revoked_at`, `replaced_by_id`, `created_at` | Rotating opaque refresh tokens with replay detection. Index on `(user_id, revoked_at)`. |
| `kyc_profiles` | `id PK`, `user_id UNIQUE FK`, `tier` (`TIER_0`/`TIER_1`/`TIER_2`), `status` (`PENDING`/`APPROVED`/`REJECTED`), `document_type`, `document_last4`, `verified_by FK`, `verified_at`, `rejection_reason` | Tiered compliance & limits (never store full raw gov ID unencrypted). |
| `accounts` | `id PK`, `account_number UNIQUE`, `owner_user_id FK NULL`, `merchant_id FK NULL`, `account_type` (`PERSONAL`/`MERCHANT`/`SYSTEM_CLEARING`/`SYSTEM_FEE_REVENUE`/`SYSTEM_SETTLEMENT`), `currency CHAR(3)`, `balance NUMERIC(19,4) NOT NULL DEFAULT 0`, `status` (`ACTIVE`/`FROZEN`/`CLOSED`), `version BIGINT NOT NULL`, `CHECK (account_type LIKE 'SYSTEM_%' OR balance >= 0)` | Cached balance protected by `FOR UPDATE` + `@Version`. Unique partial index preventing duplicate personal wallets per `(owner_user_id, currency)`. |
| `journal_transactions` | `id PK`, `reference_code UNIQUE`, `tx_type` (`DEPOSIT`/`P2P_TRANSFER`/`MERCHANT_PAYMENT`/`REFUND`/`REVERSAL`/`SETTLEMENT`), `currency CHAR(3)`, `description`, `original_journal_id FK NULL`, `created_by FK NULL`, `created_at` | Immutable header grouping balanced ledger legs. |
| `ledger_entries` | `id PK`, `journal_id FK NOT NULL`, `account_id FK NOT NULL`, `direction` (`DEBIT`/`CREDIT`), `amount NUMERIC(19,4) NOT NULL CHECK (amount > 0)`, `balance_after NUMERIC(19,4) NOT NULL`, `created_at` | **Append-only** immutable accounting rows. Index on `(account_id, created_at DESC)` and `(journal_id)`. |
| `payments` | `id PK`, `external_ref UNIQUE`, `payment_type` (`DEPOSIT`/`P2P_TRANSFER`/`MERCHANT_PAYMENT`/`REFUND`/`REVERSAL`), `source_account_id FK`, `destination_account_id FK`, `merchant_id FK NULL`, `journal_id UNIQUE FK NULL`, `original_payment_id FK NULL`, `amount NUMERIC(19,4) CHECK (amount > 0)`, `fee_amount NUMERIC(19,4) CHECK (fee_amount >= 0)`, `currency CHAR(3)`, `status`, `failure_reason`, `initiated_by FK`, `metadata JSONB`, `created_at`, `updated_at` | Business-level payment lifecycle & state machine. Indexes on `(source_account_id, created_at DESC)`, `(destination_account_id, created_at DESC)`, `(merchant_id, status)`. |
| `idempotency_keys` | `id PK`, `actor_id UUID NOT NULL`, `idempotency_key VARCHAR(128) NOT NULL`, `request_hash CHAR(64) NOT NULL`, `endpoint VARCHAR(120)`, `status` (`IN_PROGRESS`/`COMPLETED`/`FAILED`), `response_status INT`, `response_body JSONB`, `expires_at TIMESTAMPTZ`, `UNIQUE (actor_id, idempotency_key)` | Prevents duplicate execution on client retries. Index on `expires_at` for cleanup. |
| `merchants` | `id PK`, `owner_user_id UNIQUE FK`, `business_name`, `business_category`, `fee_bps INT NOT NULL DEFAULT 150`, `status` (`PENDING`/`ACTIVE`/`SUSPENDED`), `created_at`, `updated_at` | Merchant profile & basis-point fee rate (`150 bps = 1.50%`). |
| `merchant_api_keys` | `id PK`, `merchant_id FK`, `key_prefix VARCHAR(16)`, `key_hash UNIQUE CHAR(64)`, `label`, `status` (`ACTIVE`/`REVOKED`), `last_used_at`, `expires_at`, `created_at` | Hashed API keys for server-to-server merchant auth. |
| `webhook_endpoints` | `id PK`, `merchant_id FK`, `url VARCHAR(512)`, `signing_secret VARCHAR(128)`, `subscribed_events JSONB`, `status` (`ACTIVE`/`DISABLED`), `created_at` | Merchant webhook destinations & HMAC secrets. |
| `settlement_payouts` | `id PK`, `merchant_id FK`, `source_account_id FK`, `payment_id FK NULL`, `amount NUMERIC(19,4) CHECK (amount > 0)`, `currency CHAR(3)`, `bank_reference`, `status` (`REQUESTED`/`APPROVED`/`PAID`/`REJECTED`), `reviewed_by FK NULL`, `created_at`, `updated_at` | Merchant settlement withdrawal workflow. |
| `risk_alerts` | `id PK`, `payment_id FK NULL`, `user_id FK`, `rule_code VARCHAR(64)`, `severity` (`LOW`/`MEDIUM`/`HIGH`), `status` (`OPEN`/`RESOLVED_SAFE`/`CONFIRMED_FRAUD`), `details JSONB`, `reviewed_by FK NULL`, `created_at` | Velocity & limit breach alerts for Admin review. |
| `outbox_events` | `id PK`, `aggregate_type`, `aggregate_id UUID`, `event_type`, `payload JSONB`, `status` (`PENDING`/`PROCESSING`/`PUBLISHED`/`FAILED_PERMANENT`), `attempts INT DEFAULT 0`, `next_attempt_at TIMESTAMPTZ`, `last_error`, `created_at`, `published_at` | Transactional outbox table. Partial index on `(next_attempt_at) WHERE status IN ('PENDING','PROCESSING')`. |
| `webhook_deliveries` | `id PK`, `outbox_event_id FK`, `webhook_endpoint_id FK`, `attempt_number INT`, `http_status INT`, `response_snippet VARCHAR(512)`, `status` (`DELIVERED`/`FAILED`), `delivered_at` | Per-endpoint delivery audit log & debugging history. |
| `audit_logs` | `id PK`, `actor_user_id FK NULL`, `actor_role`, `action VARCHAR(100)`, `entity_type`, `entity_id`, `correlation_id`, `ip_address`, `metadata JSONB`, `created_at` | Immutable security & compliance trail. Index on `(entity_type, entity_id, created_at DESC)`. |

**Planned Flyway Migration Sequence (aligned with GitHub Issues):**
- `V1__baseline_setup.sql` (Issue #2 — baseline verification / extensions setup)
- `V2__create_identity_and_rbac_tables.sql` (Issue #5 — `users`, `roles`, `user_roles`, `refresh_tokens`, role seed data)
- `V3__create_kyc_tables.sql` (Issue #8 — `kyc_profiles`)
- `V4__create_accounts_and_ledger_tables.sql` (Issue #10 — `accounts`, system account seeds, `journal_transactions`, `ledger_entries`)
- `V5__create_payments_and_idempotency_tables.sql` (Issue #14 — `payments`, `idempotency_keys`)
- `V6__create_merchant_and_settlement_tables.sql` (Issue #19 — `merchants`, `merchant_api_keys`, `webhook_endpoints`, `settlement_payouts`)
- `V7__create_outbox_and_webhook_delivery_tables.sql` (Issue #23 — `outbox_events`, `webhook_deliveries`)
- `V8__create_risk_and_audit_tables.sql` (Issue #24 — `risk_alerts`, `audit_logs`)

### 3.4 REST API Endpoint Catalog (`/api/v1`)

| Module | Method & Path | Auth | Idempotency-Key | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **Auth** | `POST /api/v1/auth/register` | Public | No | Register customer + create default `USER` role & wallet |
| | `POST /api/v1/auth/login` | Public | No | Issue JWT access token + rotating refresh token |
| | `POST /api/v1/auth/refresh` | Public (Refresh) | No | Rotate refresh token & issue new access token |
| | `POST /api/v1/auth/logout` | Authenticated | No | Revoke current refresh token family |
| | `GET /api/v1/auth/me` | Authenticated | No | Current user profile, roles & KYC tier |
| **KYC** | `POST /api/v1/kyc/submissions` | `USER`/`MERCHANT` | No | Submit KYC verification request |
| | `GET /api/v1/kyc/me` | `USER`/`MERCHANT` | No | View own KYC status & limits |
| | `PATCH /api/v1/admin/kyc/{id}/decision` | `ADMIN` | No | Approve or reject KYC submission |
| **Accounts** | `GET /api/v1/accounts` | Authenticated | No | List current user's wallet accounts |
| | `GET /api/v1/accounts/{accountId}` | Owner/`ADMIN`/`AUDITOR` | No | Account details & current balance |
| | `GET /api/v1/accounts/{accountId}/ledger` | Owner/`ADMIN`/`AUDITOR` | No | Paginated immutable ledger statement |
| | `PATCH /api/v1/admin/accounts/{accountId}/status` | `ADMIN` | No | Freeze / unfreeze / close account |
| **Payments** | `POST /api/v1/payments/deposits` | `USER`/`ADMIN` | **Required** | Simulated wallet top-up from `SYSTEM_CLEARING` |
| | `POST /api/v1/transfers` | `USER`/`MERCHANT` | **Required** | P2P wallet transfer with fee & limits |
| | `GET /api/v1/payments` | Authenticated | No | Paginated payment history (filter by status/type/dates) |
| | `GET /api/v1/payments/{paymentId}` | Participant/`ADMIN`/`AUDITOR` | No | Payment details & linked journal reference |
| | `POST /api/v1/payments/{paymentId}/refunds` | Merchant/`ADMIN` | **Required** | Full or partial refund via compensating journal |
| **Merchants** | `POST /api/v1/merchants` | Authenticated | No | Onboard merchant profile & merchant wallet |
| | `POST /api/v1/merchants/me/api-keys` | `MERCHANT` | No | Issue API key (secret returned once!) |
| | `DELETE /api/v1/merchants/me/api-keys/{id}` | `MERCHANT` | No | Revoke merchant API key |
| | `POST /api/v1/merchants/me/webhooks` | `MERCHANT` | No | Register webhook endpoint & signing secret |
| | `POST /api/v1/merchant-payments` | Merchant API Key | **Required** | Collect customer wallet payment (S2S) |
| | `POST /api/v1/merchants/me/settlements` | `MERCHANT` | **Required** | Request payout settlement |
| | `PATCH /api/v1/admin/settlements/{id}/decision` | `ADMIN` | No | Approve / mark paid / reject payout |
| **Risk & Ops** | `GET /api/v1/admin/risk-alerts` | `ADMIN`/`AUDITOR` | No | List flagged risk alerts |
| | `PATCH /api/v1/admin/risk-alerts/{id}` | `ADMIN` | No | Resolve alert (safe / confirmed fraud) |
| | `GET /api/v1/admin/reconciliation/run` | `ADMIN`/`AUDITOR` | No | Trigger ledger & cached balance integrity check |
| | `GET /api/v1/admin/audit-logs` | `ADMIN`/`AUDITOR` | No | Search immutable compliance audit logs |
| **Health** | `GET /actuator/health` | Public | No | Liveness/readiness probe |

### 3.5 RBAC Access Matrix (Summary)

| Capability | `USER` | `MERCHANT` | `ADMIN` | `AUDITOR` |
| :--- | :---: | :---: | :---: | :---: |
| Own wallet, transfers, deposits, history | ✅ | ✅ | ❌ (ops only) | ❌ |
| Merchant API keys, webhooks, payouts | ❌ | ✅ (own) | View | View |
| Refunds | ❌ | ✅ (own payments) | ✅ (any) | ❌ |
| KYC approve/reject, freeze account, risk resolution | ❌ | ❌ | ✅ | View |
| Ledger entries, audit logs, reconciliation reports | Own ledger | Own ledger | ✅ | ✅ (read-only) |
