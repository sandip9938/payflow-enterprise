import { Component } from '@angular/core';

@Component({
  selector: 'pf-bento-grid',
  standalone: true,
  template: `
    <section class="bento-section" aria-labelledby="bento-heading">
      <div class="section-head">
        <span class="pill pill-accent mono">ENGINEERING ARCHITECTURE</span>
        <h2 id="bento-heading">Built like a real financial core, not a CRUD demo</h2>
        <p class="muted">
          Every invariant is enforced at both the domain layer and PostgreSQL 16 schema level.
        </p>
      </div>

      <div class="bento-grid">
        <article class="glass-card tile span-7">
          <div class="tile-top">
            <span class="pill pill-success mono">LEDGER · #12 / #13 / #26</span>
            <span class="sample-label mono">SAMPLE JOURNAL</span>
          </div>
          <h3>Immutable Double-Entry Ledger</h3>
          <p class="muted">
            Append-only <code class="mono">journal_transactions</code> and <code class="mono">ledger_entries</code>
            with exact <code class="mono">NUMERIC(19,4)</code> math, microsecond-ordered statement legs,
            and on-demand drift reconciliation checking <code class="mono">SUM(DEBIT) == SUM(CREDIT)</code>.
          </p>
          <div class="mini-journal mono">
            <div class="j-row">
              <span class="dir debit">DEBIT</span>
              <span class="acct">Customer Wallet (PFW-0001)</span>
              <strong>₹250.0000</strong>
            </div>
            <div class="j-row">
              <span class="dir credit">CREDIT</span>
              <span class="acct">Merchant Wallet (MRC-0042)</span>
              <strong>₹246.2500</strong>
            </div>
            <div class="j-row">
              <span class="dir credit">CREDIT</span>
              <span class="acct">SYSTEM_FEE_REVENUE (150 bps)</span>
              <strong>₹3.7500</strong>
            </div>
          </div>
        </article>

        <article class="glass-card tile span-5">
          <span class="pill pill-accent mono">CONCURRENCY · #15 / #18</span>
          <h3>Idempotent &amp; Deadlock-Free</h3>
          <p class="muted">
            PostgreSQL-backed <code class="mono">Idempotency-Key</code> with canonical SHA-256 request
            fingerprints prevents double debits on retries. Concurrent transfers acquire
            <code class="mono">SELECT … FOR UPDATE</code> locks in ascending UUID order.
          </p>
          <div class="lock-pills mono">
            <span class="lock-chip">SHA-256 Payload Hash</span>
            <span class="lock-chip">ORDER BY id ASC FOR UPDATE</span>
            <span class="lock-chip">409 Conflict Guard</span>
          </div>
        </article>

        <article class="glass-card tile span-4">
          <span class="pill pill-warn mono">OUTBOX · #23</span>
          <h3>Transactional Outbox</h3>
          <p class="muted">
            <code class="mono">FOR UPDATE SKIP LOCKED</code> polling with processing leases,
            exponential backoff retries, <code class="mono">HMAC-SHA256</code> signatures, and production
            SSRF protection on webhook URLs.
          </p>
        </article>

        <article class="glass-card tile span-4">
          <span class="pill pill-info mono">SECURITY · #6 / #7 / #19</span>
          <h3>Zero-Trust Auth &amp; API Keys</h3>
          <p class="muted">
            Stateless HS256 JWTs with rotating refresh tokens, BCrypt (cost 12) passwords,
            RBAC enforcement across 4 roles, and SHA-256 hashed <code class="mono">pf_test_…</code> merchant API keys.
          </p>
        </article>

        <article class="glass-card tile span-4">
          <span class="pill pill-error mono">COMPLIANCE · #3 / #24 / #25</span>
          <h3>Risk, Audit &amp; RFC 7807</h3>
          <p class="muted">
            Rolling 24h KYC tier caps, burst velocity rules, strictly read-only masked
            <code class="mono">audit_logs</code>, and standardized <code class="mono">ProblemDetail</code>
            errors propagated with <code class="mono">X-Correlation-Id</code>.
          </p>
        </article>
      </div>
    </section>
  `,
  styles: `
    .bento-section {
      display: flex;
      flex-direction: column;
      gap: 1.4rem;
    }
    .section-head {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 0.55rem;
      max-width: 60ch;
    }
    .section-head h2 {
      margin: 0;
      font-size: clamp(1.45rem, 3vw, 2.05rem);
      letter-spacing: -0.025em;
      line-height: 1.18;
    }
    .section-head p {
      margin: 0;
      font-size: 0.96rem;
    }
    .bento-grid {
      display: grid;
      grid-template-columns: repeat(12, minmax(0, 1fr));
      gap: 1.05rem;
    }
    .tile {
      padding: 1.4rem 1.45rem;
      display: flex;
      flex-direction: column;
      gap: 0.72rem;
      min-width: 0;
      transition: transform 180ms ease, border-color 180ms ease;
    }
    .tile:hover {
      transform: translateY(-2px);
      border-color: var(--glass-border-strong);
    }
    .span-7 {
      grid-column: span 7;
    }
    .span-5 {
      grid-column: span 5;
    }
    .span-4 {
      grid-column: span 4;
    }
    .tile-top {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }
    .sample-label {
      font-size: 0.62rem;
      color: var(--text-muted);
      letter-spacing: 0.06em;
    }
    .tile h3 {
      margin: 0.1rem 0 0;
      font-size: 1.12rem;
      letter-spacing: -0.015em;
    }
    .tile p {
      margin: 0;
      font-size: 0.87rem;
      line-height: 1.58;
    }
    .mini-journal {
      margin-top: 0.25rem;
      display: flex;
      flex-direction: column;
      gap: 0.45rem;
    }
    .j-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.6rem;
      padding: 0.52rem 0.72rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.74rem;
    }
    .dir {
      padding: 0.12rem 0.42rem;
      border-radius: 5px;
      font-size: 0.62rem;
      font-weight: 800;
      flex-shrink: 0;
    }
    .dir.debit {
      background: var(--status-error-bg);
      color: var(--status-error-fg);
    }
    .dir.credit {
      background: var(--status-success-bg);
      color: var(--status-success-fg);
    }
    .acct {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      color: var(--text-secondary);
    }
    .lock-pills {
      margin-top: auto;
      padding-top: 0.35rem;
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }
    .lock-chip {
      padding: 0.32rem 0.62rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.7rem;
      color: var(--accent-secondary);
      font-weight: 600;
    }
    .pill-info {
      background: var(--status-info-bg);
      border-color: var(--status-info-border);
      color: var(--status-info-fg);
    }
    @media (max-width: 960px) {
      .span-7,
      .span-5,
      .span-4 {
        grid-column: span 6;
      }
      .span-7 {
        grid-column: span 12;
      }
      .span-5 {
        grid-column: span 12;
      }
    }
    @media (max-width: 680px) {
      .span-7,
      .span-5,
      .span-4 {
        grid-column: span 12;
      }
    }
  `,
})
export class BentoGridComponent {}
