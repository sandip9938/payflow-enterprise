# PayFlow Enterprise — System Design & Interview Guide

This guide summarizes the real, verified engineering decisions implemented in PayFlow Enterprise (Issues #1–#27).

## 1. Architecture Overview (Database-per-Service Microservices)
- **Gateway (`:8080`):** Spring Cloud Gateway routing `/api/v1/**` with `X-Correlation-Id` sanitization/propagation.
- **`identity-kyc-service` (`:8081`, `payflow_identity`):** BCrypt(12) auth, HS256 JWT access tokens (15m), rotating SHA-256 hashed refresh tokens, RBAC (`USER`, `MERCHANT`, `ADMIN`, `AUDITOR`), KYC submission/tier limits (`TIER_0`–`TIER_2`), storing only document type + last 4 chars.
- **`wallet-ledger-service` (`:8082`, `payflow_ledger`):** Accounts, immutable double-entry `journal_transactions` & `ledger_entries` (`@Immutable`, append-only repositories), deterministic UUID row locking, paginated statements, and scheduled/on-demand ledger reconciliation.
- **`payment-service` (`:8083`, `payflow_payment`):** PostgreSQL-backed `idempotency_keys`, strict `Payment` state machine, deposits, P2P transfers with fee splits, merchant checkout orchestration, full/partial refunds, rolling 24h KYC velocity & burst risk alerts, centralized immutable `audit_logs`, and transactional outbox relay.
- **`merchant-service` (`:8084`, `payflow_merchant`):** Merchant onboarding, SHA-256 hashed S2S `X-API-Key` auth (prefix lookup + constant-time verify + throttled `last_used_at`), basis-point checkout fees, settlement payout requests & Admin decisions with reversal guard, webhook registration (SSRF guard), and HMAC-SHA256 `OutboxDispatcher`.

## 2. Core Interview Deep Dives

### Q1: How do you guarantee money is never created, destroyed, or lost on crash?
- **Exact Math:** `NUMERIC(19, 4)` in PostgreSQL + `BigDecimal` (`MoneyUtils`). Floating-point types are banned.
- **Immutable Double-Entry Ledger:** `JournalTransaction` and `LedgerEntry` are `@Immutable` with `updatable = false` columns and bare Spring Data `Repository<T, UUID>` interfaces (zero update/delete methods). Corrections (refunds, settlement rejections) always post **new compensating journals**.
- **Balance Invariant:** Every journal enforces ≥ 2 positive legs and `SUM(DEBIT) == SUM(CREDIT)`.
- **Microsecond Ordering:** Intra-journal entry timestamps are truncated to `ChronoUnit.MICROS` and incremented by `+i µs` per leg so `ORDER BY created_at DESC, id DESC` statements never scramble multi-leg same-account journals.
- **Automated Reconciliation:** `ReconciliationService` proves: (1) global `SUM(DEBIT) == SUM(CREDIT)` per currency, (2) per-journal balance + ≥ 2 legs, and (3) every `accounts.balance == SUM(CREDIT) - SUM(DEBIT)`.

### Q2: How do you prevent double-spends and AB/BA deadlocks under concurrency?
- **Deterministic Row Locking:** `AccountLockService` (`Propagation.MANDATORY`) acquires PostgreSQL `PESSIMISTIC_WRITE` locks via `WHERE id IN (...) ORDER BY id ASC FOR UPDATE`. Concurrent Alice→Bob and Bob→Alice transfers always lock accounts in the exact same ascending UUID order, eliminating AB/BA deadlocks.
- **Refund Over-Refund Protection:** `RefundService` locks the original payment row (`FOR UPDATE`) and computes `SUM(INITIATED, PENDING, PROCESSING, SUCCEEDED refunds)` so concurrent partial refunds can never exceed the original payment amount.
- **No DB Locks Across HTTP:** Remote S2S calls (`wallet-ledger`, `identity-kyc`, `payment`, `audit`) run strictly outside PostgreSQL transactions so Hikari connections are never stalled by network latency.

### Q3: How does API idempotency work across retries and crashes?
- PostgreSQL `idempotency_keys` enforces `UNIQUE(actor_id, idempotency_key)`.
- Request bodies are canonically hashed via `HashUtils.canonicalJsonSha256`.
  - Same key + same hash + same endpoint + `COMPLETED` → replays stored response.
  - Same key + different hash or endpoint → `409 IDEMPOTENCY_KEY_REUSED`.
  - Same key + `IN_PROGRESS` → `409 IDEMPOTENCY_KEY_IN_PROGRESS`.
  - Expired key → `409 IDEMPOTENCY_KEY_EXPIRED` (never silently deleted/reinserted).
- Ambiguous downstream `5xx` during ledger posting leaves the payment `PROCESSING` and key `IN_PROGRESS` rather than risking a double-charge on retry.

### Q4: How do you reliably deliver webhooks without Kafka/RabbitMQ?
- **Transactional Outbox:** `OutboxService.enqueue(...)` enforces `Propagation.MANDATORY` so events are persisted in the **same DB transaction** as payment/transfer/refund/settlement commits. A rolled-back payment leaves zero `outbox_events` rows.
- **Relay + Lease Timeout:** `PaymentOutboxRelay` and `OutboxDispatcher` claim rows via `SELECT ... FOR UPDATE SKIP LOCKED` and advance `next_attempt_at = now + processingLease` (default `30s`) so concurrent pollers never double-deliver in-flight events.
- **Signing & Retries:** Payloads are signed with `X-PayFlow-Signature: t=<unix>,v1=<hmac_sha256_hex>`. Failures retry with exponential backoff (`baseBackoff * 2^(attempt-1)`) and dead-letter to `FAILED_PERMANENT` after 5 attempts, recording every attempt in `webhook_deliveries`.
- **SSRF Protection:** Production sets `payflow.outbox.allow-insecure-http: false`, requiring `https://` and blocking `localhost`, loopback, link-local (`169.254.169.254`), site-local (RFC1918), any-local, and multicast addresses.

### Q5: How do you handle fraud velocity, auditability, and secret hygiene?
- **Risk Rules:** Pre-transfer checks enforce rolling 24-hour KYC spend caps (`422 DAILY_LIMIT_EXCEEDED` + `HIGH` alert persisted in `REQUIRES_NEW`) and burst velocity (`> 5` transfers in 60s → `MEDIUM` `VELOCITY_BURST` alert).
- **Immutable Audit Trail:** Sensitive operations (KYC decisions, account status changes w/ `reason`, settlement decisions, risk alert resolutions, API key revocations) emit `audit_logs` with MDC `correlationId` after DB commit.
- **Secret Masking:** `AuditMetadataMasker` recursively redacts sensitive keys (`password`, `secret`, `token`, `apiKey`, `authorization`, `documentNumber`, `bankAccount`, plus exact acronyms `pan`/`ssn`/`cvv`/`cvc`/`pin`) before sending over the wire and again upon ingestion.
- **Read-Only Audit API:** `GET /api/v1/admin/audit-logs` allows only `ADMIN`/`AUDITOR` and exposes zero write/delete endpoints (`405 Method Not Allowed`).

### Q6: What trade-offs / future improvements would you highlight in an interview?
1. **Extract Shared Security Module:** JWT verifier and RFC 7807 filter writers are currently duplicated across microservices (deferred to a dedicated refactoring PR to keep feature PRs focused).
2. **Event Broker / Async Audit:** Audit forwarding uses best-effort HTTP POST; moving to an outbox-backed relay or Kafka would guarantee zero dropped audit logs during transient `payment-service` outages.
3. **DNS Pinning for Webhooks:** Webhook registration checks literal/resolved IPs at registration time; pinning resolved IPs at HTTP connect time prevents DNS rebinding attacks.
4. **Notification-Webhook Microservice:** Currently `merchant-service` executes `OutboxDispatcher` directly; moving dispatch to the dedicated `notification-webhook-service` scales webhook delivery independently.
