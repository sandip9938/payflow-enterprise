import { HttpClient } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { API_CONFIG } from '../../core/config/api.config';
import { OpenApiModalComponent } from '../../shared/components/openapi-modal.component';
import { BentoGridComponent } from './components/bento-grid.component';
import { HeroCardStackComponent } from './components/hero-card-stack.component';

type GatewayHealthState = 'checking' | 'up' | 'offline';

@Component({
  selector: 'pf-landing',
  standalone: true,
  imports: [RouterLink, HeroCardStackComponent, BentoGridComponent, OpenApiModalComponent],
  template: `
    <div class="landing-page">
      <section class="hero glass-card">
        <div class="hero-copy">
          <span class="pill pill-accent mono">PAYFLOW ENTERPRISE · v1.1.0</span>
          <h1 class="gradient-title">Money moves once. Ledgers stay forever.</h1>
          <p class="subtitle muted">
            An enterprise-grade digital wallet, double-entry ledger, and merchant payment platform
            engineered with deterministic row locking, idempotent retries, and HMAC-signed webhooks.
          </p>

          <div class="cta-row">
            <a
              [routerLink]="authService.isAuthenticated() ? '/app/dashboard' : '/auth/login'"
              class="btn btn-primary"
            >
              Launch Live App
            </a>
            <button type="button" class="btn btn-ghost" (click)="openApiOpen.set(true)">
              Explore API Catalog
            </button>
          </div>

          <div class="trust-row mono">
            <span class="trust-badge">NUMERIC(19,4) + BigDecimal</span>
            <span class="trust-badge">Idempotency-Key SHA-256</span>
            <span class="trust-badge">FOR UPDATE Lock Order</span>
          </div>
        </div>

        <div class="hero-visual">
          <pf-hero-card-stack />
        </div>
      </section>

      <pf-bento-grid />

      <section class="portals-section" aria-labelledby="portals-heading">
        <div class="section-head">
          <span class="pill mono">ROLE-BASED WORKSPACES</span>
          <h2 id="portals-heading">Jump straight into a portal</h2>
          <p class="muted">
            Every workspace enforces Spring Security 6 RBAC plus frontend route guards.
          </p>
        </div>

        <div class="portal-grid">
          <a routerLink="/app/dashboard" class="glass-card portal-card">
            <div class="portal-head">
              <span class="pill pill-success mono">ROLE_USER</span>
              <span class="arrow mono">→</span>
            </div>
            <h3>Customer Wallet</h3>
            <p class="muted">
              Virtual card preview, 7-day cashflow spline chart, rolling 24h velocity guard,
              and idempotent P2P Send / Top-Up flows.
            </p>
          </a>

          <a routerLink="/app/merchant" class="glass-card portal-card">
            <div class="portal-head">
              <span class="pill pill-accent mono">ROLE_MERCHANT</span>
              <span class="arrow mono">→</span>
            </div>
            <h3>Merchant Console</h3>
            <p class="muted">
              Manage SHA-256 hashed S2S API keys, basis-point checkout payments, HMAC webhook
              subscriptions, and settlement payout requests.
            </p>
          </a>

          <a routerLink="/app/admin" class="glass-card portal-card">
            <div class="portal-head">
              <span class="pill pill-warn mono">ADMIN / AUDITOR</span>
              <span class="arrow mono">→</span>
            </div>
            <h3>Admin &amp; Auditor Ops</h3>
            <p class="muted">
              On-demand ledger reconciliation, KYC review queue, settlement decisions, risk alerts,
              account freeze controls, and immutable audit logs.
            </p>
          </a>
        </div>
      </section>

      <footer class="glass-card site-footer">
        <div class="footer-left">
          <span class="mono tech-stack">
            Java 21 · Spring Boot 3.4 · PostgreSQL 16 · Angular 18+
          </span>
          <span class="subtle small">
            Zero hardcoded credentials · Preview figures clearly marked as sample data.
          </span>
        </div>

        <div class="footer-right">
          <span
            class="pill mono health-pill"
            [class.pill-success]="healthState() === 'up'"
            [class.pill-warn]="healthState() === 'offline'"
          >
            <i
              class="health-dot"
              [class.up]="healthState() === 'up'"
              [class.offline]="healthState() === 'offline'"
            ></i>
            @switch (healthState()) {
              @case ('up') {
                GATEWAY: UP
              }
              @case ('offline') {
                GATEWAY: OFFLINE
              }
              @default {
                GATEWAY: CHECKING
              }
            }
          </span>

          <a [href]="swaggerUrl" target="_blank" rel="noopener noreferrer" class="mono small doc-link">
            Swagger UI ↗
          </a>
        </div>
      </footer>
    </div>

    <pf-openapi-modal [open]="openApiOpen()" (close)="openApiOpen.set(false)" />
  `,
  styles: `
    .landing-page {
      display: flex;
      flex-direction: column;
      gap: 2.2rem;
      overflow-x: clip;
    }
    .hero {
      position: relative;
      display: grid;
      grid-template-columns: minmax(0, 1.15fr) minmax(0, 0.95fr);
      align-items: center;
      gap: 2rem;
      padding: clamp(1.6rem, 4.5vw, 3.25rem);
      overflow: hidden;
      background:
        radial-gradient(36rem 24rem at 15% 18%, var(--aurora-1), transparent 65%),
        radial-gradient(30rem 22rem at 88% 82%, var(--aurora-2), transparent 65%),
        var(--bg-surface);
    }
    .hero-copy {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 1.05rem;
      min-width: 0;
    }
    .gradient-title {
      margin: 0;
      font-size: clamp(2rem, 4.6vw, 3.45rem);
      line-height: 1.08;
      letter-spacing: -0.035em;
      background: linear-gradient(135deg, var(--text-primary) 22%, var(--accent-primary) 62%, var(--accent-secondary) 100%);
      -webkit-background-clip: text;
      background-clip: text;
      color: transparent;
      max-width: 15ch;
    }
    .subtitle {
      margin: 0;
      font-size: clamp(0.95rem, 1.4vw, 1.05rem);
      line-height: 1.62;
      max-width: 54ch;
    }
    .cta-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.7rem;
      margin-top: 0.25rem;
    }
    .trust-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
      margin-top: 0.4rem;
    }
    .trust-badge {
      padding: 0.28rem 0.62rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.69rem;
      font-weight: 600;
      color: var(--text-secondary);
    }
    .hero-visual {
      min-width: 0;
      display: flex;
      justify-content: center;
    }
    .portals-section {
      display: flex;
      flex-direction: column;
      gap: 1.25rem;
    }
    .section-head {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 0.5rem;
    }
    .section-head h2 {
      margin: 0;
      font-size: clamp(1.35rem, 2.8vw, 1.85rem);
      letter-spacing: -0.02em;
    }
    .section-head p {
      margin: 0;
      font-size: 0.94rem;
    }
    .portal-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 1.05rem;
    }
    .portal-card {
      padding: 1.4rem;
      display: flex;
      flex-direction: column;
      gap: 0.65rem;
      transition: transform 180ms ease, border-color 180ms ease, background-color 180ms ease;
    }
    .portal-card:hover {
      transform: translateY(-3px);
      border-color: var(--accent-primary);
      background: var(--bg-hover);
    }
    .portal-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }
    .arrow {
      font-weight: 700;
      color: var(--accent-primary);
    }
    .portal-card h3 {
      margin: 0.15rem 0 0;
      font-size: 1.1rem;
    }
    .portal-card p {
      margin: 0;
      font-size: 0.86rem;
      line-height: 1.55;
    }
    .site-footer {
      padding: 1.2rem 1.4rem;
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
    }
    .footer-left {
      display: flex;
      flex-direction: column;
      gap: 0.25rem;
    }
    .tech-stack {
      font-size: 0.8rem;
      font-weight: 600;
    }
    .small {
      font-size: 0.74rem;
    }
    .footer-right {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.75rem;
    }
    .health-pill {
      font-size: 0.69rem;
    }
    .health-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--text-muted);
      display: inline-block;
    }
    .health-dot.up {
      background: var(--status-success-fg);
      box-shadow: 0 0 8px var(--status-success-fg);
    }
    .health-dot.offline {
      background: var(--status-warn-fg);
    }
    .doc-link {
      color: var(--accent-primary);
      font-weight: 600;
    }
    @media (max-width: 960px) {
      .hero {
        grid-template-columns: 1fr;
      }
      .portal-grid {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class LandingComponent implements OnInit {
  readonly authService = inject(AuthService);
  private readonly http = inject(HttpClient);

  readonly openApiOpen = signal(false);
  readonly healthState = signal<GatewayHealthState>('checking');
  readonly swaggerUrl = API_CONFIG.openApiDocs[2].url;

  ngOnInit(): void {
    this.checkGatewayHealth();
  }

  private checkGatewayHealth(): void {
    this.http.get<{ status?: string }>(`${API_CONFIG.baseUrl}/actuator/health`).subscribe({
      next: (res) => {
        this.healthState.set(res?.status === 'UP' ? 'up' : 'offline');
      },
      error: () => {
        this.healthState.set('offline');
      },
    });
  }
}
