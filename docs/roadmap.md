# FinTech – PayFlow Enterprise: Development Roadmap & GitHub Backlog

> **Document Scope:** Phases 4 & 5 (Roadmap, Branching & Git Workflow, Milestones, Labels, and Complete Issue Breakdown)
> **Architecture Note:** Restructured into **Multi-Module Maven Microservices** — see service ownership map below before starting any issue.
> **Rule:** **One issue at a time · One feature branch per issue · Explicit merge approval required for every PR**

### Microservice Ownership Map (Where to Implement Each Issue)

| Issues | Target Module | Port | Logical Database |
| :--- | :--- | :--- | :--- |
| #1 – #4 *(Done)* | Parent POM, `libs/payflow-common`, `services/api-gateway`, CI & Dockerfiles | `8080` (GW) | — |
| #5 – #9 *(Auth #5–#7 Done; KYC #8–#9 next)* | `services/identity-kyc-service` | `8081` | `payflow_identity` |
| #10 – #13 | `services/wallet-ledger-service` | `8082` | `payflow_ledger` |
| #14 – #18 | `services/payment-service` | `8083` | `payflow_payment` |
| #19 – #22 | `services/merchant-service` | `8084` | `payflow_merchant` |
| #23 | `services/payment-service` (outbox publisher) + `services/notification-webhook-service` (consumer/delivery) | `8083` / `8085` | `payflow_payment` / `payflow_webhook` |
| #24 – #27 | `services/payment-service` (risk/audit) + `services/wallet-ledger-service` (reconciliation) + platform docs | `8082` / `8083` | `payflow_ledger` / `payflow_payment` |
| #28 – #30, #37 – #41 | Angular 18+ Frontend *(start after backend milestones complete)* | `4200` | Calls `api-gateway` (`:8080`) |
| #42 – #45 | `docs/` (Technical BA, Analytics & UAT Pack) | — | — |

---

## Phase 4: Development Roadmap (8 Milestones)

```mermaid
flowchart LR
    M1["M1: Foundation & Infra (#1-#4)"] --> M2["M2: Identity, Auth & KYC (#5-#9)"]
    M2 --> M3["M3: Accounts & Double-Entry Ledger (#10-#13)"]
    M3 --> M4["M4: Payments, Idempotency & Concurrency (#14-#18)"]
    M4 --> M5["M5: Merchant Platform, Refunds & Outbox (#19-#23)"]
    M5 --> M6["M6: Risk, Audit, Reconciliation & Release (#24-#27)"]
    M6 --> M7["M7: Angular Portal & Final Delivery (#28-#30, #37-#41)"]
    M6 --> M8["M8: Technical BA, Analytics & UAT (#42-#45)"]
```

| Milestone | Target Outcome | Issues | Exit Gate |
| :--- | :--- | :--- | :--- |
| **M1: Foundation & Infrastructure** | Spring Boot 3.4 skeleton, PostgreSQL + Flyway + Testcontainers, RFC 7807 error handling, MDC logging, CI | #1 – #4 *(Done)* | `./mvnw verify` green in GitHub Actions; Docker Compose DB healthy |
| **M2: Identity, Auth & KYC** | User registration, BCrypt, JWT + rotating refresh tokens, RBAC, KYC tiers & admin approval | #5 – #9 *(#5–#6 Done)* | Auth & RBAC integration tests passing; no PII leaks |
| **M3: Accounts & Double-Entry Ledger** | Wallet provisioning, system accounts, immutable `journal_transactions` & `ledger_entries`, deterministic locking | #10 – #13 | Balanced-entry invariants proven; ledger statement pagination verified |
| **M4: Payments, Idempotency & Concurrency** | Deposits, P2P transfers, fees, state machine, `Idempotency-Key`, concurrent deadlock/double-spend stress tests | #14 – #18 | Multi-threaded Testcontainers tests prove zero double spending & zero deadlocks |
| **M5: Merchant Platform, Refunds & Outbox** | Merchant onboarding, hashed API keys, S2S payments, refunds, settlements, transactional outbox + HMAC webhooks | #19 – #23 | End-to-end payment → outbox → signed webhook delivery verified |
| **M6: Risk, Audit, Reconciliation & Release** | Velocity limits, risk alerts, audit logs, reconciliation job, OpenAPI polish, Docker image, README & resume pack | #24 – #27 | Reconciliation proves `SUM(DEBIT) == SUM(CREDIT)` & zero drift; full CI green |
| **M7: Angular Frontend & Final Demo** | Angular 18+ Dark/Light portal (Marketing landing, Customer Wallet, Payments/KYC, Merchant Console, Admin Ops), E2E | #28 – #30, #37 – #41 | Live backend + Angular integrated via Docker Compose |
| **M8: Technical BA, Analytics & UAT Pack** | BRD, FRD, Business Rules, RACI/RAID, Swimlane flows, Edge-Case & Compliance notes, RTM, Gherkin stories, API Data Mapping, PostgreSQL KPI SQL & UAT Sign-off | #42 – #45 | All docs aligned with verified schema/APIs; KPI SQL executed against real PostgreSQL 16 |

---

## Strict Git Workflow (16 Steps — Applied to Every Single Issue)

```text
main (production-ready releases only)
 └── develop (integration branch — protected, PR only)
      ├── feature/issue-01-project-skeleton
      ├── feature/issue-02-postgres-flyway-testcontainers
      └── fix/issue-XX-short-description
```

1. Fetch latest remote changes (`git fetch origin`).
2. Update local `develop` (`git checkout develop && git pull origin develop`).
3. Create dedicated branch from `develop` (`git checkout -b feature/issue-XX-short-name`).
4. Implement **only** the assigned issue locally.
5. Run unit and integration tests.
6. Fix all introduced errors.
7. Review full `git diff`.
8. Commit using Conventional Commits (`feat(payment): ...`, `chore(init): ...`, `test(ledger): ...`).
9. Push feature branch (`git push -u origin feature/issue-XX-...`).
10. Verify every acceptance criterion is met.
11. Open Pull Request targeting `develop` (never `main`).
12. Complete PR review + CI validation.
13. **STOP** and request explicit merge permission from the developer.
14. Only after explicit approval, merge into `develop`.
15. Verify merge and close/update the issue.
16. Move to the next issue.

---

## GitHub Labels Taxonomy

| Category | Label | Color | Description |
| :--- | :--- | :--- | :--- |
| **Type** | `type:chore` | `#bfd4f2` | Build, config, tooling, CI setup |
| | `type:feature` | `#0e8a16` | New user-facing or system capability |
| | `type:security` | `#d93f0b` | Authentication, authorization, crypto, hardening |
| | `type:testing` | `#5319e7` | Concurrency, integration, QA suites |
| | `type:docs` | `#0075ca` | Documentation, OpenAPI, diagrams |
| | `type:bug` | `#b60205` | Defect fix |
| **Module** | `mod:common`, `mod:identity`, `mod:kyc`, `mod:account`, `mod:ledger`, `mod:payment`, `mod:merchant`, `mod:risk`, `mod:outbox`, `mod:audit`, `mod:frontend`, `mod:devops`, `mod:ba` | `#c5def5` / `#1d76db` | Domain module ownership |
| **Priority** | `priority:critical`, `priority:high`, `priority:medium`, `priority:low` | `#e99695` / `#f9d0c4` | Delivery priority |

---

## Phase 5: Complete Small GitHub Issues Backlog (39 Issues)

> Tracked live on GitHub (`sandip9938/payflow-enterprise`) across 8 Milestones (note: GitHub PRs `#31–#36` share the repository sequence, so extra M7 UI issues are `#37–#41` and M8 Technical BA issues are `#42–#45`).

### Milestone 1 — Foundation & Infrastructure

#### Issue #1: Initialize Spring Boot 3.4 project skeleton, Maven setup, and baseline config
- **Objective:** Bootstrap a clean Java 21 + Spring Boot 3.4 Maven repository (`payflow-enterprise`) with modular package conventions, profiles, Actuator health, and local PostgreSQL Docker Compose.
- **Business Requirements:** Establish a maintainable, reproducible foundation for all future FinTech modules without premature business logic.
- **Technical Requirements:** Java 21 LTS, Spring Boot 3.4.x, `spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-actuator`, `spring-boot-starter-test`, no Lombok, `application.yml` with `dev`/`test`/`prod` profiles, Maven Wrapper (`mvnw`), `.gitignore`, `.editorconfig`, `docker-compose.yml` (PostgreSQL 16 with healthcheck).
- **Implementation Scope:** Project scaffolding, root `PayFlowApplication`, profile configs, Actuator health endpoint exposure, baseline `README.md` stub, `PayFlowApplicationTests` context smoke test. **No JPA/Flyway/Security/entities yet.**
- **Dependencies:** None (first issue).
- **Expected Files/Modules:** `pom.xml`, `mvnw`, `.gitignore`, `.editorconfig`, `docker-compose.yml`, `src/main/java/com/payflow/PayFlowApplication.java`, `src/main/resources/application*.yml`, `src/test/java/com/payflow/PayFlowApplicationTests.java`, `README.md`.
- **Acceptance Criteria:** (1) `./mvnw clean verify` passes without needing external DB running. (2) `/actuator/health` returns `UP`. (3) `docker-compose.yml` defines PostgreSQL 16 with persistent volume & healthcheck. (4) No unused dependencies or future domain code.
- **Testing Requirements:** `@SpringBootTest` smoke test + MockMvc assertion on `GET /actuator/health` returning HTTP `200` and `status: UP`.
- **Definition of Done:** Code reviewed, diff clean, tests pass, PR opened to `develop`, CI green, merged only after explicit approval.

#### Issue #2: Configure PostgreSQL, Spring Data JPA, Flyway, and Testcontainers base
- **Objective:** Wire real database connectivity with strict schema validation and Testcontainers integration test base.
- **Business Requirements:** Ensure all future financial tables are strictly versioned, auditable, and tested against real PostgreSQL 16.
- **Technical Requirements:** Add `spring-boot-starter-data-jpa`, `postgresql`, `flyway-core`, `flyway-database-postgresql`, `testcontainers` (`junit-jupiter`, `postgresql`). Set `spring.jpa.hibernate.ddl-auto=validate`, `open-in-view=false`. Add `BaseEntity` (`createdAt`, `updatedAt` in UTC `Instant`).
- **Implementation Scope:** Dependencies, Flyway config, empty/commented `V0__baseline_extensions.sql` (e.g., `pgcrypto` or clean baseline check), `BaseEntity`, `AbstractIntegrationTest` singleton Testcontainers PG 16 base.
- **Dependencies:** Issue #1.
- **Expected Files/Modules:** `pom.xml`, `common/persistence/BaseEntity.java`, `application*.yml`, `db/migration/V1__baseline_setup.sql`, `test/.../support/AbstractIntegrationTest.java`.
- **Acceptance Criteria:** App starts with `ddl-auto=validate`; `AbstractIntegrationTest` boots PG 16, runs Flyway, verifies DB connection.
- **Testing Requirements:** Integration test asserting Flyway history table has baseline migration applied.
- **Definition of Done:** Passing Testcontainers test, reviewed, PR merged to `develop` with approval.

#### Issue #3: Implement global exception handling (RFC 7807 ProblemDetail) and correlation ID logging
- **Objective:** Standardize error responses and request traceability across every API endpoint.
- **Business Requirements:** Clients and support teams need consistent, safe error messages and traceable request IDs without leaking stack traces or PII.
- **Technical Requirements:** `CorrelationIdFilter` (reads/generates `X-Correlation-Id`, sets MDC, echoes header), `GlobalExceptionHandler` using Spring `ProblemDetail`, base `PayFlowException` hierarchy (`ResourceNotFoundException`, `ConflictException`, `BusinessRuleException`, `ForbiddenOperationException`), validation field-error formatting.
- **Implementation Scope:** `common/web` + `common/exception` + `PagedResponse<T>` record + `MoneyUtils` (scale validation helper).
- **Dependencies:** Issue #2.
- **Expected Files/Modules:** `common/web/CorrelationIdFilter.java`, `common/web/PagedResponse.java`, `common/exception/*.java`, `common/util/MoneyUtils.java`.
- **Acceptance Criteria:** Every handled exception returns `application/problem+json` with `errorCode`, `correlationId`, `timestamp`; unexpected exceptions return safe `500`.
- **Testing Requirements:** `@WebMvcTest` covering `400`, `404`, `409`, `422`, `500`, and `X-Correlation-Id` echo/generation.
- **Definition of Done:** All tests pass, clean diff, approved PR merged.

#### Issue #4: Add GitHub Actions CI pipeline and multi-stage Dockerfile
- **Objective:** Automate build/test verification on every PR and containerize the app cleanly.
- **Business Requirements:** Prevent broken code from reaching `develop` and guarantee consistent runtime packaging.
- **Technical Requirements:** `.github/workflows/ci.yml` running `./mvnw -B verify` on JDK 21 (with Testcontainers support on Ubuntu runner) on PRs and pushes to `develop`/`main`. Multi-stage non-root `docker/Dockerfile` with `.dockerignore`.
- **Implementation Scope:** CI workflow + Dockerfile + Maven caching + update `README.md` run instructions.
- **Dependencies:** Issue #3.
- **Expected Files/Modules:** `.github/workflows/ci.yml`, `docker/Dockerfile`, `.dockerignore`, `README.md`.
- **Acceptance Criteria:** CI workflow triggers on PR and passes green; Docker image builds cleanly as non-root user.
- **Testing Requirements:** Actual CI run on PR + local `docker build` verification.
- **Definition of Done:** CI green on GitHub, PR approved and merged. **Milestone 1 Complete.**

---

### Milestone 2 — Identity, Authentication & KYC

#### Issue #5: Create identity database schema (`users`, `roles`, `user_roles`, `refresh_tokens`) and entities
- **Objective:** Build Flyway migration and clean JPA entities for users, roles, and refresh tokens.
- **Business Requirements:** Store user credentials securely and support multiple roles per user plus revocable refresh tokens.
- **Technical Requirements:** Flyway `V2__create_identity_and_rbac_tables.sql`, role seed rows (`ROLE_USER`, `ROLE_MERCHANT`, `ROLE_ADMIN`, `ROLE_AUDITOR`), explicit JPA entities (no Lombok `@Data`), repositories.
- **Implementation Scope:** SQL migration, entities, enums (`UserStatus`, `RoleName`), Spring Data repositories.
- **Dependencies:** Issue #4.
- **Expected Files/Modules:** `V2__create_identity_and_rbac_tables.sql`, `identity/domain/*.java`, `identity/repository/*.java`.
- **Acceptance Criteria:** Constraints enforce unique email & token hash; `ddl-auto=validate` passes; roles seeded idempotently.
- **Testing Requirements:** Repository integration tests via Testcontainers (unique violations, role mapping).
- **Definition of Done:** Tests green, PR reviewed & merged.

#### Issue #6: Implement Spring Security 6 JWT utility, BCrypt config, and deny-by-default filter chain
- **Objective:** Set up stateless JWT authentication and method security without login endpoints yet.
- **Business Requirements:** Protect all non-public endpoints by default and verify bearer tokens cryptographically.
- **Technical Requirements:** `JwtTokenService` (sign/verify HS256, secret from config/env, 15-min expiry), `JwtAuthenticationFilter`, `SecurityConfig` (stateless, deny-by-default, custom 401/403 RFC 7807 entry points), `@EnableMethodSecurity`, `BCryptPasswordEncoder(12)`.
- **Implementation Scope:** Security config, token service, current-user helper (`SecurityUtils`), filter ordering after `CorrelationIdFilter`.
- **Dependencies:** Issue #5.
- **Expected Files/Modules:** `identity/security/*.java`, `common/config/SecurityConfig.java`.
- **Acceptance Criteria:** Unauthenticated requests to `/api/v1/**` return RFC 7807 `401`; valid JWT populates `SecurityContext`; expired/tampered JWT rejected.
- **Testing Requirements:** Unit tests for `JwtTokenService` (valid, expired, tampered, wrong secret) + MockMvc security tests.
- **Definition of Done:** Tests pass, no hardcoded prod secrets, PR merged.

#### Issue #7: Implement registration, login, rotating refresh tokens, logout, and `/me` endpoints
- **Objective:** Deliver complete authentication API lifecycle with refresh token replay detection.
- **Business Requirements:** Customers must register, sign in, refresh sessions securely, and log out with immediate revocation.
- **Technical Requirements:** `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /auth/me`. Store only `SHA-256(refresh_token)` in DB; rotate on every refresh; if a revoked token is replayed, revoke entire `family_id`.
- **Implementation Scope:** DTO records, `AuthService`, `RefreshTokenService`, `AuthController`.
- **Dependencies:** Issue #6.
- **Expected Files/Modules:** `identity/api/*.java`, `identity/service/*.java`.
- **Acceptance Criteria:** Duplicate email returns `409`; weak password returns `400`; refresh returns new token pair & revokes old; replay revokes token family and returns `401`.
- **Testing Requirements:** Integration tests covering full auth lifecycle + token replay attack simulation.
- **Definition of Done:** Tests green, PR reviewed & merged.

#### Issue #8: Add KYC schema, submission endpoint, and tier limits configuration
- **Objective:** Enable users to submit KYC requests and define configurable per-tier transaction limits.
- **Business Requirements:** Compliance requires limiting unverified (`TIER_0`) users and unlocking higher limits after verification.
- **Technical Requirements:** `V3__create_kyc_tables.sql`, `KycProfile`, `KycTier` (`TIER_0`, `TIER_1`, `TIER_2`), `KycLimitProperties` (`@ConfigurationProperties`), `POST /api/v1/kyc/submissions`, `GET /api/v1/kyc/me`.
- **Implementation Scope:** Migration, entity, repo, service, controller, config properties. Never store full raw national IDs—store only type + last 4 digits.
- **Dependencies:** Issue #7.
- **Expected Files/Modules:** `V3__create_kyc_tables.sql`, `kyc/**`.
- **Acceptance Criteria:** New users default to `TIER_0`; valid submission persists `PENDING`; duplicate pending submission rejected with `409`.
- **Testing Requirements:** Integration tests for submission, retrieval, and validation rules.
- **Definition of Done:** Tests green, PR merged.

#### Issue #9: Implement Admin KYC approval/rejection endpoint with RBAC protection
- **Objective:** Allow only `ROLE_ADMIN` to approve or reject KYC submissions and upgrade user tier.
- **Business Requirements:** Prevent unauthorized privilege/limit upgrades; record verifier and timestamp.
- **Technical Requirements:** `PATCH /api/v1/admin/kyc/{id}/decision`, `@PreAuthorize("hasRole('ADMIN')")`, rejection requires reason, state transition validation (`PENDING → APPROVED/REJECTED`).
- **Implementation Scope:** Admin endpoint + service transition rules.
- **Dependencies:** Issue #8.
- **Expected Files/Modules:** `kyc/api/AdminKycController.java`, `kyc/service/KycService.java`.
- **Acceptance Criteria:** `ROLE_USER` gets `403`; `ROLE_ADMIN` can approve (upgrades tier) or reject (requires reason); re-deciding finalized KYC returns `409`.
- **Testing Requirements:** MockMvc/IT tests for RBAC (`USER`, `AUDITOR`, `ADMIN`) and state rules.
- **Definition of Done:** Tests green, PR merged. **Milestone 2 Complete.**

---

### Milestone 3 — Accounts & Double-Entry Ledger

#### Issue #10: Create `accounts` schema, system account seeds, and account provisioning service
- **Objective:** Create wallet account model supporting personal, merchant, and system clearing/fee/settlement accounts.
- **Business Requirements:** Every customer owns a unique wallet per currency; platform maintains system accounting buckets.
- **Technical Requirements:** `V4__create_accounts_and_ledger_tables.sql` (`accounts`, `journal_transactions`, `ledger_entries`—schema for M3 together or split cleanly; keeping `accounts` + `ledger` together in V4 is tidy), `CHECK (balance >= 0)` for non-system accounts, `@Version`, deterministic `account_number` generator, seed `SYSTEM_CLEARING`, `SYSTEM_FEE_REVENUE`, `SYSTEM_SETTLEMENT` (INR default). Auto-create personal wallet inside registration hook (clean event/service call).
- **Implementation Scope:** `account/domain`, `account/repository`, `account/service`, SQL constraints.
- **Dependencies:** Issue #9.
- **Expected Files/Modules:** `V4__create_accounts_and_ledger_tables.sql`, `account/domain/*.java`, `account/repository/*.java`, `account/service/AccountService.java`.
- **Acceptance Criteria:** System accounts seeded idempotently; negative balance rejected at DB level for user wallets; duplicate personal wallet per `(user, currency)` prevented.
- **Testing Requirements:** Testcontainers tests verifying constraints & auto-wallet creation on register.
- **Definition of Done:** Tests green, PR merged.

#### Issue #11: Implement account read endpoints and Admin freeze/unfreeze controls
- **Objective:** Expose wallet read APIs with strict ownership checks and admin status management.
- **Business Requirements:** Users view only their own wallets; Admins can freeze suspicious accounts to halt fund movement.
- **Technical Requirements:** `GET /api/v1/accounts`, `GET /api/v1/accounts/{accountId}`, `PATCH /api/v1/admin/accounts/{accountId}/status` (`ACTIVE`/`FROZEN`/`CLOSED`).
- **Implementation Scope:** `AccountController`, `AdminAccountController`, ownership enforcement.
- **Dependencies:** Issue #10.
- **Expected Files/Modules:** `account/api/*.java`, `account/service/AccountService.java`.
- **Acceptance Criteria:** Alice cannot read Bob's account (`403`); `AUDITOR` can read any account; only `ADMIN` can freeze/unfreeze.
- **Testing Requirements:** Security & ownership IT tests.
- **Definition of Done:** Tests green, PR merged.

#### Issue #12: Build immutable double-entry `LedgerService` with balanced-journal validation
- **Objective:** Implement the core accounting engine that posts balanced `DEBIT`/`CREDIT` entries atomically.
- **Business Requirements:** Guarantee that money is never created or destroyed—every journal must strictly balance to zero.
- **Technical Requirements:** `LedgerPostingCommand` (list of legs), validate ≥ 2 legs, all amounts `> 0`, same currency, `SUM(DEBIT) == SUM(CREDIT)`, **deterministic ascending `accountId` `PESSIMISTIC_WRITE` lock acquisition**, update `accounts.balance` using liability rule (`CREDIT` adds, `DEBIT` subtracts), record `balance_after` on each `ledger_entries` row. No update/delete repository methods exposed.
- **Implementation Scope:** `ledger/domain`, `ledger/repository`, `ledger/service/LedgerService.java`, `account/service/AccountLockService.java`.
- **Dependencies:** Issue #11.
- **Expected Files/Modules:** `ledger/domain/*.java`, `ledger/service/LedgerService.java`, `account/service/AccountLockService.java`.
- **Acceptance Criteria:** Unbalanced journal rejected; insufficient balance on non-system account rejected and rolled back cleanly; balanced posting updates balances & writes immutable entries.
- **Testing Requirements:** Unit tests for balance math & validation + Testcontainers rollback test.
- **Definition of Done:** Tests green, code reviewed line-by-line, PR merged.

#### Issue #13: Add paginated ledger statement endpoint (`GET /accounts/{id}/ledger`)
- **Objective:** Allow owners, Admins, and Auditors to query chronological immutable account statements.
- **Business Requirements:** Provide auditable transaction history with date-range filtering and bounded pagination.
- **Technical Requirements:** Composite index `(account_id, created_at DESC)`, Spring `Pageable` capped at max size 100, filter by `from`/`to` timestamps and `direction`.
- **Implementation Scope:** Read query DTOs + controller + query specs/JPQL.
- **Dependencies:** Issue #12.
- **Expected Files/Modules:** `ledger/api/LedgerController.java`, `ledger/repository/LedgerEntryRepository.java`.
- **Acceptance Criteria:** Proper ownership checks; returns `balanceAfter`, `direction`, `amount`, `referenceCode`; no N+1 queries.
- **Testing Requirements:** Integration test verifying pagination, ordering, date filters, and access control.
- **Definition of Done:** Tests green, PR merged. **Milestone 3 Complete.**

---

### Milestone 4 — Payments, Idempotency & Concurrency

#### Issue #14: Create `payments` and `idempotency_keys` schema + payment state machine
- **Objective:** Persist payment lifecycle records and enforce legal state transitions.
- **Business Requirements:** Track business status separately from accounting entries and prevent impossible states.
- **Technical Requirements:** `V5__create_payments_and_idempotency_tables.sql`, `Payment` entity, `PaymentStatus` enum with `canTransitionTo(next)` state-machine logic, `PaymentType`, `IdempotencyKey` entity.
- **Implementation Scope:** Migration, domain model, state machine unit tests, repositories.
- **Dependencies:** Issue #13.
- **Expected Files/Modules:** `V5__create_payments_and_idempotency_tables.sql`, `payment/domain/*.java`, `payment/repository/*.java`.
- **Acceptance Criteria:** Invalid transitions throw `InvalidStateTransitionException` (`409`); unique `(actor_id, idempotency_key)` enforced.
- **Testing Requirements:** Parameterized unit tests for every legal and illegal transition.
- **Definition of Done:** Tests green, PR merged.

#### Issue #15: Implement PostgreSQL-backed `IdempotencyService`
- **Objective:** Make all money-moving endpoints safely retryable via `Idempotency-Key` header.
- **Business Requirements:** Retrying a payment after a timeout must return the original result without double charging.
- **Technical Requirements:** Required `Idempotency-Key` header (8–128 chars), SHA-256 canonical request hash, store `IN_PROGRESS → COMPLETED` with status code + JSON body, return `409` on payload mismatch or concurrent in-flight collision.
- **Implementation Scope:** `IdempotencyService`, header extraction helper, tests.
- **Dependencies:** Issue #14.
- **Expected Files/Modules:** `payment/service/IdempotencyService.java`, `payment/domain/IdempotencyRecord.java`.
- **Acceptance Criteria:** Same key + same payload replays cached response; same key + different payload returns `409`; missing header returns `400`.
- **Testing Requirements:** Unit + Testcontainers tests including unique-constraint race condition handling.
- **Definition of Done:** Tests green, PR merged.

#### Issue #16: Implement wallet top-up / deposit endpoint (`POST /api/v1/payments/deposits`)
- **Objective:** Fund user wallets safely from `SYSTEM_CLEARING` with full idempotency and double-entry posting.
- **Business Requirements:** Enable users (or test flows) to load money into wallets with traceable records.
- **Technical Requirements:** Amount scale check (max 2 decimals for INR/USD), active account check, KYC max single deposit check, atomic `Payment` + `LedgerService.post()` + `IdempotencyService.complete()`.
- **Implementation Scope:** `PaymentService.deposit()`, `PaymentController`.
- **Dependencies:** Issue #15.
- **Expected Files/Modules:** `payment/api/PaymentController.java`, `payment/service/PaymentService.java`.
- **Acceptance Criteria:** Deposit increases wallet balance, debits `SYSTEM_CLEARING`, creates balanced ledger entries, replays safely on retry.
- **Testing Requirements:** Integration tests for happy path, frozen wallet, negative/zero amount, and idempotent retry.
- **Definition of Done:** Tests green, PR merged.

#### Issue #17: Implement P2P wallet transfer with fee calculation (`POST /api/v1/transfers`) & history APIs
- **Objective:** Deliver core wallet-to-wallet transfers with atomic fee routing and payment search APIs.
- **Business Requirements:** Users transfer money instantly to another wallet; PayFlow collects configured transfer fee (if > 0); self-transfers and mismatched currencies blocked.
- **Technical Requirements:** `POST /api/v1/transfers` (idempotent), `GET /api/v1/payments`, `GET /api/v1/payments/{id}`. Supports 2-leg (zero fee) or 3-leg (`DEBIT sender`, `CREDIT receiver`, `CREDIT SYSTEM_FEE_REVENUE`) balanced journal.
- **Implementation Scope:** Transfer orchestration, fee policy config, payment read/filter APIs.
- **Dependencies:** Issue #16.
- **Expected Files/Modules:** `payment/service/TransferService.java`, `payment/service/FeePolicyService.java`, `payment/api/PaymentController.java`.
- **Acceptance Criteria:** Self-transfer returns `422`; insufficient funds returns `422` without partial write; balances match ledger entries identically.
- **Testing Requirements:** Integration tests for happy path, fee split, frozen sender/receiver, currency mismatch, and pagination filters.
- **Definition of Done:** Tests green, PR merged.

#### Issue #18: Add multi-threaded concurrency, double-spend, and deadlock Testcontainers suite
- **Objective:** Prove under real concurrent load that PayFlow never double-spends or deadlocks.
- **Business Requirements:** High-confidence evidence that locking & idempotency work in production PostgreSQL.
- **Technical Requirements:** `ExecutorService` + `CountDownLatch` tests against real PostgreSQL 16:
  1. 10 concurrent ₹200 transfers from an account holding ₹500 → **exactly 2 succeed, 8 fail with `422`**, final balance = ₹100.
  2. Bidirectional simultaneous transfers (A→B and B→A, 20 threads) → **zero PostgreSQL deadlocks**, exact conservation of total money!
  3. 5 simultaneous retries with identical `Idempotency-Key` → **exactly 1 journal posted**.
- **Implementation Scope:** Test suite only (+ bug fixes if any test reveals a race!).
- **Dependencies:** Issue #17.
- **Expected Files/Modules:** `src/test/java/com/payflow/payment/PaymentConcurrencyIT.java`.
- **Acceptance Criteria:** All concurrency assertions pass deterministically across repeated runs; `SUM(DEBIT) == SUM(CREDIT)` verified after stress test.
- **Testing Requirements:** Automated in `./mvnw verify`.
- **Definition of Done:** Tests green in CI, PR merged. **Milestone 4 Complete.**

---

### Milestone 5 — Merchant Platform, Refunds & Transactional Outbox

#### Issue #19: Create merchant schema, onboarding API, and hashed API key management
- **Objective:** Let businesses onboard as merchants, get a merchant wallet, and manage API keys securely.
- **Business Requirements:** Merchants integrate server-to-server using revocable API keys; secrets are never stored in plaintext.
- **Technical Requirements:** `V6__create_merchant_and_settlement_tables.sql`, `POST /api/v1/merchants`, `POST /api/v1/merchants/me/api-keys`, `DELETE /api/v1/merchants/me/api-keys/{id}`, `MerchantApiKeyAuthenticationFilter` (`X-API-Key`).
- **Implementation Scope:** Merchant onboarding, role grant (`ROLE_MERCHANT`), merchant wallet creation, API key hashing & auth filter.
- **Dependencies:** Issue #18.
- **Expected Files/Modules:** `V6__create_merchant_and_settlement_tables.sql`, `merchant/**`.
- **Acceptance Criteria:** Plaintext secret shown once on creation; DB holds only prefix + SHA-256 hash; revoked keys return `401`.
- **Testing Requirements:** IT tests covering onboarding, key issuance, auth success, and revoked key rejection.
- **Definition of Done:** Tests green, PR merged.

#### Issue #20: Implement S2S merchant checkout payment (`POST /api/v1/merchant-payments`)
- **Objective:** Allow authenticated merchants to collect wallet payments with basis-point platform fees.
- **Business Requirements:** E-commerce checkout deducts customer balance, credits merchant net of fee, and credits `SYSTEM_FEE_REVENUE`.
- **Technical Requirements:** Authenticated via `X-API-Key`, mandatory `Idempotency-Key`, computes fee using merchant `fee_bps` (`ROUND_HALF_EVEN`), posts balanced 3-leg journal.
- **Implementation Scope:** `MerchantPaymentController`, `MerchantPaymentService`.
- **Dependencies:** Issue #19.
- **Expected Files/Modules:** `merchant/api/MerchantPaymentController.java`, `payment/service/MerchantPaymentService.java`.
- **Acceptance Criteria:** Accurate `fee_bps` math (e.g., 150 bps on ₹1,000 = ₹15.00 fee, ₹985.00 net to merchant); invalid API key rejected; idempotent retries safe.
- **Testing Requirements:** Unit tests on `fee_bps` rounding + full IT test.
- **Definition of Done:** Tests green, PR merged.

#### Issue #21: Implement full & partial refunds (`POST /api/v1/payments/{id}/refunds`)
- **Objective:** Support refunds using immutable compensating journal transactions.
- **Business Requirements:** Refunds never mutate historical rows; partial refunds cannot exceed original settled amount.
- **Technical Requirements:** Links `original_payment_id` and `original_journal_id`; locks original payment & accounts; updates status to `PARTIALLY_REFUNDED` or `REFUNDED`; validates remaining refundable amount atomically.
- **Implementation Scope:** `RefundService`, controller route, authorization (payment's merchant or `ADMIN`).
- **Dependencies:** Issue #20.
- **Expected Files/Modules:** `payment/service/RefundService.java`, `payment/api/PaymentController.java`.
- **Acceptance Criteria:** Over-refund rejected with `422`; two partial refunds summing to full amount transition status to `REFUNDED`; original ledger untouched.
- **Testing Requirements:** IT tests for full refund, multiple partial refunds, over-refund, and unauthorized refund (`403`).
- **Definition of Done:** Tests green, PR merged.

#### Issue #22: Implement merchant settlement payouts & Admin decision workflow
- **Objective:** Allow merchants to request payouts from their merchant wallet to external bank references.
- **Business Requirements:** Funds leave merchant wallet into `SYSTEM_SETTLEMENT` cleanly with admin approval/rejection auditability.
- **Technical Requirements:** `POST /api/v1/merchants/me/settlements`, `PATCH /api/v1/admin/settlements/{id}/decision` (`APPROVED`/`PAID`/`REJECTED`). Rejection triggers reversal journal back to merchant wallet (or reserves cleanly on request).
- **Implementation Scope:** `SettlementService`, merchant & admin endpoints.
- **Dependencies:** Issue #21.
- **Expected Files/Modules:** `merchant/api/SettlementController.java`, `merchant/service/SettlementService.java`.
- **Acceptance Criteria:** Cannot withdraw more than available balance; rejected payout restores merchant funds cleanly with balanced reversal journal.
- **Testing Requirements:** IT tests for approve/paid and reject/reversal lifecycle.
- **Definition of Done:** Tests green, PR merged.

#### Issue #23: Implement Transactional Outbox, webhook registration & HMAC-SHA256 dispatcher
- **Objective:** Guarantee reliable, signed merchant webhook delivery without Kafka.
- **Business Requirements:** Merchants must reliably receive payment/refund/settlement events even if their server is temporarily down.
- **Technical Requirements:** `V7__create_outbox_and_webhook_delivery_tables.sql`, `POST /api/v1/merchants/me/webhooks`, `OutboxService.enqueue()` called **inside** payment/refund/settlement TX, scheduled `OutboxDispatcher` (`SELECT ... FOR UPDATE SKIP LOCKED`), HMAC-SHA256 `X-PayFlow-Signature` header, exponential backoff (max 5 attempts → `FAILED_PERMANENT`), `webhook_deliveries` audit log.
- **Implementation Scope:** `outbox/**` + hook calls in `payment`/`merchant`.
- **Dependencies:** Issue #22.
- **Expected Files/Modules:** `V7__create_outbox_and_webhook_delivery_tables.sql`, `outbox/**`, `merchant/api/WebhookController.java`.
- **Acceptance Criteria:** Rolled-back payment produces **zero** outbox rows; committed payment delivers signed webhook verified with HMAC; 500 response triggers retry backoff & logs delivery attempt.
- **Testing Requirements:** Testcontainers + WireMock (or embedded HTTP test server) verifying HMAC header, rollback atomicity, and retry exhaustion.
- **Definition of Done:** Tests green, PR merged. **Milestone 5 Complete.**

---

### Milestone 6 — Risk, Audit, Reconciliation & Production Release

#### Issue #24: Implement KYC velocity limits & rule-based `risk_alerts` module
- **Objective:** Enforce daily spend caps and flag suspicious rapid transfer bursts.
- **Business Requirements:** Protect customers and platform from runaway scripts or compromised wallets.
- **Technical Requirements:** `V8__create_risk_and_audit_tables.sql`, daily rolling sum query against `payments`, `TIER_0`/`TIER_1`/`TIER_2` caps, rapid-burst detection (e.g., > 5 transfers in 60s), `GET /api/v1/admin/risk-alerts`, `PATCH /api/v1/admin/risk-alerts/{id}`.
- **Implementation Scope:** `risk/**` + pre-transfer check hook in `TransferService`.
- **Dependencies:** Issue #23.
- **Expected Files/Modules:** `V8__create_risk_and_audit_tables.sql`, `risk/**`.
- **Acceptance Criteria:** Exceeding daily cap blocks transfer (`422`) and creates alert; Admin resolves alert as safe/fraud; non-admins get `403`.
- **Testing Requirements:** Unit + IT tests for daily cap and burst rule.
- **Definition of Done:** Tests green, PR merged.

#### Issue #25: Implement immutable `audit_logs` service & Admin/Auditor query endpoint
- **Objective:** Record sensitive compliance/admin actions across identity, KYC, accounts, payouts, and risk.
- **Business Requirements:** Auditors need an immutable timeline of *who changed what, when, and under which correlation ID*.
- **Technical Requirements:** `AuditService.record(...)`, mask sensitive values, `GET /api/v1/admin/audit-logs` with filters (`actor`, `action`, `entityType`, date range).
- **Implementation Scope:** `audit/**` + hooks in Admin KYC, account freeze, settlement decision, risk resolution, API key revoke.
- **Dependencies:** Issue #24.
- **Expected Files/Modules:** `audit/**`.
- **Acceptance Criteria:** Every sensitive action creates an audit entry with `correlationId`; no update/delete endpoints exist.
- **Testing Requirements:** IT tests confirming audit rows written and queryable by `ADMIN` & `AUDITOR` only.
- **Definition of Done:** Tests green, PR merged.

#### Issue #26: Implement ledger reconciliation engine & scheduled integrity job
- **Objective:** Prove mathematically that the entire ledger is balanced and zero cached balances have drifted.
- **Business Requirements:** Detect anomalies immediately before customer reports.
- **Technical Requirements:** `ReconciliationService` checks (1) global `SUM(DEBIT) == SUM(CREDIT)` per currency, (2) per-journal balance check, (3) every `accounts.balance == SUM(CREDIT) - SUM(DEBIT)` from `ledger_entries`. Scheduled daily + `GET /api/v1/admin/reconciliation/run`.
- **Implementation Scope:** SQL aggregation queries, report DTO, scheduled job, Admin/Auditor endpoint.
- **Dependencies:** Issue #25.
- **Expected Files/Modules:** `ledger/service/ReconciliationService.java`, `ledger/api/AdminReconciliationController.java`.
- **Acceptance Criteria:** Returns `HEALTHY` on clean DB; deliberately corrupted test balance is detected and reported in `discrepancies`.
- **Testing Requirements:** IT test for clean DB + tampered balance detection test.
- **Definition of Done:** Tests green, PR merged.

#### Issue #27: OpenAPI polish, Docker Compose full stack, README, release & interview pack
- **Objective:** Prepare the backend for portfolio showcase, deployment, and technical interviews.
- **Business Requirements:** Any recruiter or engineer can run PayFlow Enterprise in 1 command and understand its architecture in 2 minutes.
- **Technical Requirements:** Complete SpringDoc OpenAPI annotations & bearer/API-key security schemes, `docker-compose.yml` running `app` + `postgres`, verified clean build, professional `README.md` with Mermaid diagrams, API examples, resume bullets (strictly verified features only!), and `docs/interview-guide.md`.
- **Implementation Scope:** Docs, OpenAPI config, full Compose stack, v1.0.0 release notes.
- **Dependencies:** Issue #26.
- **Expected Files/Modules:** `common/config/OpenApiConfig.java`, `docker-compose.yml`, `README.md`, `docs/interview-guide.md`, `docs/api-examples.http`.
- **Acceptance Criteria:** `docker compose up --build` starts DB + API cleanly; Swagger UI loads and executes auth + transfer flow; all tests green.
- **Testing Requirements:** End-to-end smoke script against running container.
- **Definition of Done:** PR merged, release candidate verified. **Milestone 6 Complete.**

---

### Milestone 7 — Angular Frontend Portal & Final Integration

#### Issue #28: Scaffold Angular 18+ Dark/Light design system, JWT interceptor & auth UI
- **Objective:** Create a clean Angular SPA connected to PayFlow backend with automatic JWT refresh handling.
- **Dependencies:** Issue #27.
- **Acceptance Criteria:** Users register/login, refresh token works seamlessly on 401, protected route guards enforce roles.

#### Issue #29: Build Customer Wallet Overview (virtual card, cashflow chart) & idempotent Send/Top-Up UI
- **Objective:** Give customers a clean responsive dashboard showing wallet balance, top-up, and idempotent P2P transfer form (generating UUID `Idempotency-Key`).
- **Dependencies:** Issue #28.
- **Acceptance Criteria:** Full end-to-end top-up → transfer works against live Docker backend with RFC 7807 error display.

#### Issue #30: Build Admin & Auditor Ops Console (RBAC, recon, KYC, settlements, risk, audit logs)
- **Objective:** Provide role-gated Admin/Auditor operational views.
- **Dependencies:** Issue #29.
- **Acceptance Criteria:** Full role-gated workflows verified against live backend.

#### Issues #37 – #41 *(Additional M7-UI Issues tracked on GitHub)*
- **#37:** Build modern Dark/Light marketing landing page (Website mode)
- **#38:** Build Payments History, State Machine modal, Ledger Statement & KYC Upgrade UI
- **#39:** Build Merchant Console part 1 (onboarding, S2S payments & refunds)
- **#40:** Build Merchant Console part 2 (API keys, webhooks & payouts)
- **#41:** Full-stack E2E smoke tests, Dark/Light screenshots & v1.1.0 release **Milestone 7 Complete.**

---

### Milestone 8 — Technical BA, Analytics & UAT Pack *(Dual-Track TBA Portfolio)*

#### Issue #42: Create BRD, FRD, Business Rules Catalog, RACI & RAID log
- **Objective:** Produce formal requirements artifacts defining business goals (`BG-XX`), scope boundaries, explicit business rules (`BR-XX`), stakeholder RACI ownership, and RAID/CR governance logs.
- **Business Requirements:** Single unambiguous source of truth separating business rules from technical implementation.
- **Technical Requirements:** Markdown docs under `docs/ba/` with unique stable IDs (`BG-XX`, `FR-XX`, `BR-XX`, `CR-XX`, `R-XX`/`A-XX`/`I-XX`/`D-XX`).
- **Implementation Scope:** `docs/ba/BRD.md`, `docs/ba/FRD-business-rules.md`, `docs/ba/RACI-RAID-log.md`. Zero backend code changes.
- **Dependencies:** None for baseline draft; refine after M2–M6 so every rule matches verified code.
- **Expected Files/Modules:** `docs/ba/BRD.md`, `docs/ba/FRD-business-rules.md`, `docs/ba/RACI-RAID-log.md`.
- **Acceptance Criteria:** Unique stable IDs for all goals/rules; explicit In-Scope vs Out-of-Scope (v2 deferred items); complete RACI matrix; ≥6 real FinTech risks with mitigations.
- **Testing Requirements:** Review confirming alignment with `docs/architecture.md` and implemented behavior.
- **Definition of Done:** Reviewed, clean `git diff`, PR targeting `develop`, merged only after explicit approval.

#### Issue #43: Create swimlane process flows, edge-case matrix & compliance notes
- **Objective:** Document end-to-end As-Is vs To-Be Mermaid workflows, exhaustive failure/edge-case rules, and conceptual FinTech compliance controls.
- **Business Requirements:** Minimize missed edge cases in QA/UAT and showcase KYC/AML, PII masking, auditability, and PCI-DSS scope awareness.
- **Technical Requirements:** GitHub-rendered Mermaid diagrams for 4 core flows + tabular Edge-Case Matrix + conceptual compliance notes (clearly marked conceptual, not legal advice).
- **Implementation Scope:** `docs/ba/process-flows.md`, `docs/ba/edge-case-matrix.md`, `docs/ba/compliance-notes.md`.
- **Dependencies:** Issue #42.
- **Expected Files/Modules:** `docs/ba/process-flows.md`, `docs/ba/edge-case-matrix.md`, `docs/ba/compliance-notes.md`.
- **Acceptance Criteria:** 4 valid Mermaid flows; ≥15 FinTech failure scenarios mapped to HTTP/error codes & ledger impact; PII/secret/PCI-DSS rationale documented.
- **Testing Requirements:** Mermaid render verification + error-code cross-check against `docs/architecture.md`.
- **Definition of Done:** Reviewed, clean `git diff`, PR targeting `develop`, merged only after explicit approval.

#### Issue #44: Create RTM, Gherkin user stories & API source-to-target data mapping
- **Objective:** Trace business goals end-to-end to requirements, GitHub issues, API endpoints, DB columns, and test cases via RTM, BDD Gherkin (`Given/When/Then`) stories, and API Data Mapping.
- **Business Requirements:** Enable complete impact analysis when business rules change.
- **Technical Requirements:** Markdown tables connecting `BG-XX → FR/BR-XX → Issue # → Endpoint → DB Table.Column → Error Code → Test → Status`; Gherkin happy/negative/boundary stories; payload-to-column mapping.
- **Implementation Scope:** `docs/ba/RTM.md`, `docs/ba/user-stories-gherkin.md`, `docs/ba/api-data-mapping.md`.
- **Dependencies:** Issue #42, Issue #43 (best finalized after M6).
- **Expected Files/Modules:** `docs/ba/RTM.md`, `docs/ba/user-stories-gherkin.md`, `docs/ba/api-data-mapping.md`.
- **Acceptance Criteria:** Traces `FR-01`–`FR-13`; positive/negative/boundary Gherkin scenarios; full field/type/validation/masking/webhook mapping; zero fabricated `Passed` statuses.
- **Testing Requirements:** Cross-check against Flyway migrations, OpenAPI schema, and test classes.
- **Definition of Done:** Reviewed, clean `git diff`, PR targeting `develop`, merged only after explicit approval.

#### Issue #45: Create PostgreSQL KPI SQL analytics pack & UAT test plan/sign-off sheet
- **Objective:** Deliver real PostgreSQL 16 KPI analytics queries and a persona-based UAT Test Plan & Sign-Off Sheet.
- **Business Requirements:** Provide measurable visibility into payment health, revenue, risk, and release readiness.
- **Technical Requirements:** 10 core FinTech KPI SQL queries (TPV/GMV, Success Rate, Failure Breakdown, Fee Revenue/Take Rate, Refund Rate, Merchant Leaderboard, KYC Funnel, Settlement Aging, Risk Alert Breakdown, Ledger Reconciliation Check) + persona-based UAT scripts with entry/exit criteria & sign-off table.
- **Implementation Scope:** `docs/analytics/kpi-queries.sql`, `docs/ba/UAT-plan.md`.
- **Dependencies:** Issue #26 (for live SQL verification against final schema).
- **Expected Files/Modules:** `docs/analytics/kpi-queries.sql`, `docs/ba/UAT-plan.md`.
- **Acceptance Criteria:** All SQL queries match real PostgreSQL 16 schema with zero syntax errors; all 10 KPIs include business interpretation; UAT covers all 4 personas; queries executed against real PG 16 sample data.
- **Testing Requirements:** Execute `kpi-queries.sql` against migrated PostgreSQL 16 database with sample data.
- **Definition of Done:** Reviewed, verified, PR targeting `develop`, merged only after explicit approval. **Milestone 8 Complete.**

---

## Project Progress Report (Live Tracker)

| Metric | Value |
| :--- | :--- |
| **Total Issues** | 39 (27 Backend+DevOps, 8 Angular Frontend, 4 Technical BA & Analytics) |
| **Completed Issues** | 6 (`#1–#6` merged via PRs `#31–#36`) |
| **Pending Issues** | 33 |
| **Blocked Issues** | 0 |
| **Open PRs** | 1 *(this M8 docs PR once opened)* |
| **Merged PRs** | 6 (`#31–#36`) |
| **Current Milestone** | Milestone 2 — Identity, Auth & KYC |
| **Next Active Engineering Issue** | **Issue #7** (`feat(identity): register, login, rotating refresh tokens, logout & /me`) |
| **Test Status** | M1 + #5–#6 passing in merged PRs (re-verify on #7) |
