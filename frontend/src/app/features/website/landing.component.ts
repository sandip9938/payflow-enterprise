import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { API_CONFIG } from '../../core/config/api.config';

@Component({
  selector: 'pf-landing',
  standalone: true,
  imports: [RouterLink],
  template: `
    <section class="hero glass-card">
      <span class="pill pill-accent mono">PAYFLOW ENTERPRISE · v1.0 BACKEND READY</span>
      <h1>Digital Wallet, Double-Entry Ledger &amp; Merchant Payment Platform</h1>
      <p class="subtitle muted">
        Built with Java 21, Spring Boot 3.4, PostgreSQL 16, deterministic row locking,
        transactional outbox HMAC webhooks, and zero-trust JWT authentication.
      </p>
      <div class="actions">
        <a
          [routerLink]="authService.isAuthenticated() ? '/app/me' : '/auth/register'"
          class="btn btn-primary"
        >
          {{ authService.isAuthenticated() ? 'Open Session Profile' : 'Create Wallet Account' }}
        </a>
        <a routerLink="/auth/login" class="btn btn-ghost">Sign In</a>
        <a [href]="docs[0].url" target="_blank" rel="noopener noreferrer" class="btn btn-ghost">
          Explore OpenAPI ↗
        </a>
      </div>
    </section>

    <section class="grid">
      <article class="glass-card feature">
        <span class="pill pill-success mono">ACID</span>
        <h3>Immutable Double-Entry</h3>
        <p class="muted">
          <code>NUMERIC(19,4)</code> liability accounting with balanced debit/credit journals,
          ascending UUID row locks, and daily reconciliation.
        </p>
      </article>
      <article class="glass-card feature">
        <span class="pill pill-accent mono">IDEMPOTENT</span>
        <h3>Safe Retries &amp; Refunds</h3>
        <p class="muted">
          PostgreSQL-backed <code>Idempotency-Key</code> with canonical SHA-256 request hashing
          and compensating reversal journals.
        </p>
      </article>
      <article class="glass-card feature">
        <span class="pill pill-warn mono">RELIABLE</span>
        <h3>Outbox &amp; Signed Webhooks</h3>
        <p class="muted">
          <code>FOR UPDATE SKIP LOCKED</code> polling with processing lease timeouts,
          HMAC-SHA256 signatures, backoff retries, and SSRF protection.
        </p>
      </article>
    </section>
  `,
  styles: `
    .hero {
      padding: clamp(2rem, 5vw, 3.6rem);
      margin-bottom: 1.5rem;
    }
    h1 {
      margin: 1rem 0 0.75rem;
      font-size: clamp(1.9rem, 4vw, 2.95rem);
      line-height: 1.12;
      letter-spacing: -0.03em;
      max-width: 22ch;
    }
    .subtitle {
      font-size: 1rem;
      line-height: 1.6;
      max-width: 62ch;
      margin: 0 0 1.5rem;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.7rem;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(250px, 1fr));
      gap: 1.1rem;
    }
    .feature {
      padding: 1.35rem;
    }
    .feature h3 {
      margin: 0.75rem 0 0.45rem;
      font-size: 1.05rem;
    }
    .feature p {
      margin: 0;
      font-size: 0.87rem;
      line-height: 1.55;
    }
  `,
})
export class LandingComponent {
  readonly authService = inject(AuthService);
  readonly docs = API_CONFIG.openApiDocs;
}
