# PayFlow Enterprise — 5-Minute Live Demo Script (`v1.1.0`)

Use this walkthrough for technical interviews, architecture reviews, and portfolio demos against the full Docker Compose stack (`http://localhost:4200`).

---

## Pre-Demo Setup (1 min before)

```bash
docker compose up -d --build --wait
docker compose ps
```

Verify:
- Angular SPA: `http://localhost:4200`
- API Gateway Health: `http://localhost:4200/actuator/health` (proxied cleanly via Nginx)
- Swagger UIs: `http://localhost:8081`–`8084/swagger-ui.html`

---

## Minute 0:00 – 0:45 — Marketing Website & Design System (`/` )

1. Open `http://localhost:4200` (**`✦ Website`** mode).
2. Highlight the **Aurora Mesh Hero**, embossed virtual wallet card (`SAMPLE PREVIEW`), live status badges (`RECON: HEALTHY`, `DR = CR`, `WEBHOOK 200 OK · HMAC`), and **asymmetrical Bento grid** explaining core invariants (`NUMERIC(19,4)`, `SELECT ... FOR UPDATE`, `FOR UPDATE SKIP LOCKED`, `audit_logs`).
3. Toggle **Dark (`Obsidian Aurora`) ↔ Light (`Porcelain Glass`)** in the navbar.
4. Show the live footer indicator: **`GATEWAY: UP`**.
5. Open **OpenAPI Explorer** from the navbar to show the searchable `/api/v1` catalog with `Bearer`, `X-API-Key`, and `Idempotency-Key` requirements.

---

## Minute 0:45 – 2:00 — Customer Wallet & Idempotent Money Movement

1. Click **Launch Live App** → register a new user (BCrypt cost 12 auto-provisions an INR wallet).
2. On **`/app/dashboard`**, show the hero balance (`NUMERIC(19,4)`), metallic virtual card, 7-day cashflow spline chart, and rolling 24h **Daily Velocity & Limits** meter.
3. Click **Top-Up** (`/app/transfers?tab=deposit`):
   - Note the auto-generated UUID v4 **`Idempotency-Key`**.
   - Submit **₹2,000.00**.
   - Click **Replay Same Key** → prove the balance stays identical (**idempotent replay** — zero double credit!).
   - Click **Regenerate** → receipt clears cleanly and a fresh UUID v4 key is issued.
4. Switch to **Send P2P Transfer** (`/app/transfers?tab=transfer`):
   - Enter a second registered user's wallet UUID and show the live **Balanced Double-Entry Preview** (`SUM(DEBIT) == SUM(CREDIT)`).

---

## Minute 2:00 – 3:00 — Payments History, State Machine & KYC Upgrade

1. Open **Payments & Ledger** (`/app/payments`).
2. Click any payment row → show the **Payment Lifecycle Detail Modal** (`INITIATED → PENDING → PROCESSING → SUCCEEDED`, linked `journalId`, `externalRef`, exact fee).
3. Switch to **Ledger Statement** (`/app/payments?tab=ledger`):
   - Filter by `direction` (`DEBIT` / `CREDIT`) and UTC date range.
   - Click **Export CSV ↓** to download `payflow-statement-*.csv` with formula-injection neutralization and exact 4-decimal `balanceAfter`.
4. Open **KYC & Limits** (`/app/kyc`):
   - Show the `TIER_0` / `TIER_1` / `TIER_2` limit matrix.
   - Submit a KYC upgrade using **document type + last 4 alphanumeric characters only** (no raw government IDs collected).
   - Attempt a duplicate submit → show clean **409 Conflict** handling.

---

## Minute 3:00 – 4:00 — Merchant Console (Onboarding, API Keys, Webhooks & Payouts)

1. Open **Merchant Console** (`/app/merchant`):
   - Onboard a business (`POST /api/v1/merchants`); point out automatic JWT refresh granting `ROLE_MERCHANT`.
   - Show KPI strip: merchant wallet balance, `fee_bps` (`ROUND_HALF_EVEN`), and HMAC webhook SLA.
2. **API Keys tab:** generate a key → show the **One-Time Secret Modal** (`prefix` + `SHA-256` hash warning) → close modal to prove plaintext is wiped from browser memory → revoke with confirmation modal.
3. **Webhooks tab:** attempt an `http://` URL (blocked by validator), then register an `https://` endpoint subscribed to `PAYMENT_SUCCEEDED`, `REFUND_SUCCEEDED`, `SETTLEMENT_PAID`.
4. **Settlements tab:** request a payout with UUID v4 `Idempotency-Key` (note `422 INSUFFICIENT_FUNDS` guard on overdraft).

---

## Minute 4:00 – 5:00 — Admin & Auditor Ops Console (`/app/admin`)

1. Sign in as **`ROLE_ADMIN`** and run **Ledger Reconciliation** (`GET /api/v1/admin/reconciliation/run`) → show **`HEALTHY`**, exact per-currency `SUM(DEBIT)` vs `SUM(CREDIT)`, and zero drift.
2. Show **KYC Queue** (mandatory non-empty rejection reason modal, per-row tier memory), **Settlements** (irreversible reversal confirmation modal), **Risk Alerts**, **Accounts** (freeze/unfreeze), and **Immutable Audit Logs** (filterable with copyable `correlationId`).
3. Contrast with **`ROLE_AUDITOR`** → show **`ROLE_AUDITOR · READ-ONLY MODE`** pill where every mutation button across all tabs is hidden.

---

## Closing Talking Points

- **Precision:** `NUMERIC(19,4)` + `BigDecimal` across Java and PostgreSQL (never `float`/`double`).
- **Concurrency:** Deterministic ascending UUID `SELECT ... FOR UPDATE` row locking + PostgreSQL-backed idempotency.
- **Reliability:** Transactional outbox (`FOR UPDATE SKIP LOCKED`), lease timeouts, exponential backoff, HMAC-SHA256 webhooks.
- **Security:** Stateless HS256 JWT + refresh rotation, hashed `X-API-Key`, masked `audit_logs`, non-root Docker containers across all 7 services (6 Spring Boot + Angular Nginx).
