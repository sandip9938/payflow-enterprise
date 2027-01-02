import { Component, EventEmitter, HostListener, Input, Output, computed, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { API_CONFIG } from '../../core/config/api.config';

export type HttpMethod = 'GET' | 'POST' | 'PATCH' | 'DELETE';
export type AuthScheme = 'Bearer' | 'X-API-Key' | 'Public';

export interface OpenApiEndpointItem {
  service: string;
  method: HttpMethod;
  path: string;
  auth: AuthScheme;
  roles: string;
  idempotencyRequired: boolean;
  summary: string;
}

export const OPENAPI_ENDPOINTS: readonly OpenApiEndpointItem[] = [
  // Identity & KYC (:8081)
  { service: 'Identity & KYC', method: 'POST', path: '/api/v1/auth/register', auth: 'Public', roles: 'Any', idempotencyRequired: false, summary: 'Register customer account & auto-provision INR wallet' },
  { service: 'Identity & KYC', method: 'POST', path: '/api/v1/auth/login', auth: 'Public', roles: 'Any', idempotencyRequired: false, summary: 'Authenticate with email/password for JWT + refresh token' },
  { service: 'Identity & KYC', method: 'POST', path: '/api/v1/auth/refresh', auth: 'Public', roles: 'Any', idempotencyRequired: false, summary: 'Rotate refresh token and issue new access JWT' },
  { service: 'Identity & KYC', method: 'POST', path: '/api/v1/auth/logout', auth: 'Bearer', roles: 'Authenticated', idempotencyRequired: false, summary: 'Revoke refresh token session' },
  { service: 'Identity & KYC', method: 'GET', path: '/api/v1/auth/me', auth: 'Bearer', roles: 'Authenticated', idempotencyRequired: false, summary: 'Fetch current user profile & RBAC roles' },
  { service: 'Identity & KYC', method: 'POST', path: '/api/v1/kyc/submissions', auth: 'Bearer', roles: 'USER, MERCHANT', idempotencyRequired: false, summary: 'Submit KYC document (stores masked last4 only)' },
  { service: 'Identity & KYC', method: 'GET', path: '/api/v1/kyc/me', auth: 'Bearer', roles: 'Authenticated', idempotencyRequired: false, summary: 'View current KYC tier, status & velocity limits' },
  { service: 'Identity & KYC', method: 'PATCH', path: '/api/v1/admin/kyc/{id}/decision', auth: 'Bearer', roles: 'ADMIN', idempotencyRequired: false, summary: 'Approve (upgrade tier) or reject (reason required) KYC submission' },

  // Wallet & Ledger (:8082)
  { service: 'Wallet & Ledger', method: 'GET', path: '/api/v1/accounts', auth: 'Bearer', roles: 'Authenticated', idempotencyRequired: false, summary: 'List caller wallets sorted deterministically' },
  { service: 'Wallet & Ledger', method: 'GET', path: '/api/v1/accounts/{accountId}', auth: 'Bearer', roles: 'Owner, ADMIN, AUDITOR', idempotencyRequired: false, summary: 'Inspect wallet account details & balance' },
  { service: 'Wallet & Ledger', method: 'GET', path: '/api/v1/accounts/{accountId}/ledger', auth: 'Bearer', roles: 'Owner, ADMIN, AUDITOR', idempotencyRequired: false, summary: 'Paginated immutable double-entry ledger statement' },
  { service: 'Wallet & Ledger', method: 'PATCH', path: '/api/v1/admin/accounts/{accountId}/status', auth: 'Bearer', roles: 'ADMIN', idempotencyRequired: false, summary: 'Freeze, unfreeze, or close a wallet account' },
  { service: 'Wallet & Ledger', method: 'GET', path: '/api/v1/admin/reconciliation/run', auth: 'Bearer', roles: 'ADMIN, AUDITOR', idempotencyRequired: false, summary: 'Execute double-entry & cached balance drift reconciliation' },

  // Payment, Risk & Audit (:8083)
  { service: 'Payment, Risk & Audit', method: 'POST', path: '/api/v1/payments/deposits', auth: 'Bearer', roles: 'USER, ADMIN', idempotencyRequired: true, summary: 'Idempotent simulated wallet top-up' },
  { service: 'Payment, Risk & Audit', method: 'POST', path: '/api/v1/transfers', auth: 'Bearer', roles: 'USER, MERCHANT', idempotencyRequired: true, summary: 'Idempotent P2P transfer with fee split & risk guard' },
  { service: 'Payment, Risk & Audit', method: 'GET', path: '/api/v1/payments', auth: 'Bearer', roles: 'Authenticated', idempotencyRequired: false, summary: 'Paginated payment history filtered by date/type' },
  { service: 'Payment, Risk & Audit', method: 'POST', path: '/api/v1/payments/{paymentId}/refunds', auth: 'Bearer', roles: 'USER, MERCHANT, ADMIN', idempotencyRequired: true, summary: 'Full or partial compensating journal refund' },
  { service: 'Payment, Risk & Audit', method: 'GET', path: '/api/v1/admin/risk-alerts', auth: 'Bearer', roles: 'ADMIN, AUDITOR', idempotencyRequired: false, summary: 'List velocity & limit risk alerts with filters' },
  { service: 'Payment, Risk & Audit', method: 'PATCH', path: '/api/v1/admin/risk-alerts/{alertId}', auth: 'Bearer', roles: 'ADMIN', idempotencyRequired: false, summary: 'Resolve alert as RESOLVED_SAFE or CONFIRMED_FRAUD' },
  { service: 'Payment, Risk & Audit', method: 'GET', path: '/api/v1/admin/audit-logs', auth: 'Bearer', roles: 'ADMIN, AUDITOR', idempotencyRequired: false, summary: 'Strictly read-only immutable audit log query' },

  // Merchant & Webhooks (:8084)
  { service: 'Merchant & Webhooks', method: 'POST', path: '/api/v1/merchants', auth: 'Bearer', roles: 'USER, MERCHANT', idempotencyRequired: false, summary: 'Onboard merchant profile & provision merchant wallet' },
  { service: 'Merchant & Webhooks', method: 'POST', path: '/api/v1/merchants/me/api-keys', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: false, summary: 'Create SHA-256 hashed S2S API key (shown once)' },
  { service: 'Merchant & Webhooks', method: 'DELETE', path: '/api/v1/merchants/me/api-keys/{keyId}', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: false, summary: 'Revoke merchant API key' },
  { service: 'Merchant & Webhooks', method: 'POST', path: '/api/v1/merchant-payments', auth: 'X-API-Key', roles: 'Merchant S2S', idempotencyRequired: true, summary: 'Collect S2S checkout payment with basis-point fee' },
  { service: 'Merchant & Webhooks', method: 'POST', path: '/api/v1/merchants/me/webhooks', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: false, summary: 'Register HMAC-SHA256 signed webhook endpoint' },
  { service: 'Merchant & Webhooks', method: 'GET', path: '/api/v1/merchants/me/webhooks', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: false, summary: 'List registered webhook subscriptions' },
  { service: 'Merchant & Webhooks', method: 'POST', path: '/api/v1/merchants/me/settlements', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: true, summary: 'Request merchant settlement payout debit' },
  { service: 'Merchant & Webhooks', method: 'GET', path: '/api/v1/merchants/me/settlements', auth: 'Bearer', roles: 'MERCHANT', idempotencyRequired: false, summary: 'List caller merchant settlement payouts' },
  { service: 'Merchant & Webhooks', method: 'PATCH', path: '/api/v1/admin/settlements/{settlementId}/decision', auth: 'Bearer', roles: 'ADMIN', idempotencyRequired: false, summary: 'Approve, mark PAID, or REJECT (compensating reversal)' },
];

@Component({
  selector: 'pf-openapi-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    @if (open) {
      <div class="backdrop" (click)="close.emit()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="OpenAPI 3 Quick Explorer"
          (click)="$event.stopPropagation()"
        >
          <header class="modal-head">
            <div>
              <span class="pill pill-accent mono">OPENAPI 3 QUICK EXPLORER</span>
              <h2>PayFlow /api/v1 Endpoint Catalog</h2>
            </div>
            <button type="button" class="btn btn-ghost close-btn" (click)="close.emit()" aria-label="Close OpenAPI explorer">
              ✕
            </button>
          </header>

          <div class="swagger-links">
            @for (doc of docs; track doc.port) {
              <a [href]="doc.url" target="_blank" rel="noopener noreferrer" class="swagger-chip mono">
                <span>{{ doc.label }}</span>
                <span class="port">:{{ doc.port }} ↗</span>
              </a>
            }
          </div>

          <div class="filter-row">
            <input
              type="text"
              class="search-input"
              placeholder="Filter by path, service, auth scheme, role, or description..."
              [ngModel]="query()"
              (ngModelChange)="query.set($event)"
            />
            <span class="pill mono">{{ filtered().length }} endpoints</span>
          </div>

          <div class="endpoint-list">
            @for (ep of filtered(); track ep.method + ep.path) {
              <div class="ep-row">
                <div class="ep-main">
                  <span class="method-pill mono" [attr.data-method]="ep.method">{{ ep.method }}</span>
                  <code class="ep-path mono">{{ ep.path }}</code>
                </div>
                <p class="ep-summary muted">{{ ep.summary }}</p>
                <div class="ep-meta mono">
                  <span class="pill">{{ ep.service }}</span>
                  <span
                    class="pill"
                    [class.pill-accent]="ep.auth === 'Bearer'"
                    [class.pill-warn]="ep.auth === 'X-API-Key'"
                    [class.pill-success]="ep.auth === 'Public'"
                  >
                    {{ ep.auth }}
                  </span>
                  @if (ep.idempotencyRequired) {
                    <span class="pill pill-warn">Idempotency-Key</span>
                  }
                  <span class="subtle">{{ ep.roles }}</span>
                </div>
              </div>
            } @empty {
              <p class="empty muted">No endpoints match "{{ query() }}".</p>
            }
          </div>
        </div>
      </div>
    }
  `,
  styles: `
    .backdrop {
      position: fixed;
      inset: 0;
      z-index: 1050;
      display: flex;
      justify-content: center;
      align-items: center;
      padding: 1.5rem 1rem;
      background: rgba(5, 8, 16, 0.64);
      backdrop-filter: blur(7px);
    }
    .modal {
      width: min(860px, 100%);
      max-height: 86vh;
      display: flex;
      flex-direction: column;
      overflow: hidden;
      padding: 1.35rem 1.45rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
      gap: 0.9rem;
    }
    .modal-head {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
    }
    .modal-head h2 {
      margin: 0.45rem 0 0;
      font-size: 1.2rem;
    }
    .close-btn {
      padding: 0.35rem 0.65rem;
      font-size: 0.9rem;
    }
    .swagger-links {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }
    .swagger-chip {
      display: inline-flex;
      align-items: center;
      gap: 0.4rem;
      padding: 0.35rem 0.72rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      font-size: 0.73rem;
      transition: border-color 150ms ease, background-color 150ms ease;
    }
    .swagger-chip:hover {
      background: var(--bg-hover);
      border-color: var(--accent-primary);
    }
    .swagger-chip .port {
      color: var(--accent-primary);
      font-weight: 700;
    }
    .filter-row {
      display: flex;
      align-items: center;
      gap: 0.65rem;
    }
    .search-input {
      flex: 1;
      padding: 0.58rem 0.8rem;
      border-radius: var(--radius-sm);
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      color: var(--text-primary);
      font-size: 0.85rem;
    }
    .endpoint-list {
      overflow-y: auto;
      display: flex;
      flex-direction: column;
      gap: 0.55rem;
      padding-right: 0.25rem;
    }
    .ep-row {
      padding: 0.72rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      display: flex;
      flex-direction: column;
      gap: 0.35rem;
    }
    .ep-main {
      display: flex;
      align-items: center;
      gap: 0.55rem;
      flex-wrap: wrap;
    }
    .method-pill {
      padding: 0.14rem 0.48rem;
      border-radius: 5px;
      font-size: 0.68rem;
      font-weight: 800;
      min-width: 56px;
      text-align: center;
    }
    .method-pill[data-method='GET'] {
      background: var(--status-success-bg);
      color: var(--status-success-fg);
      border: 1px solid var(--status-success-border);
    }
    .method-pill[data-method='POST'] {
      background: var(--accent-soft);
      color: var(--accent-primary);
      border: 1px solid rgba(99, 102, 241, 0.35);
    }
    .method-pill[data-method='PATCH'] {
      background: var(--status-warn-bg);
      color: var(--status-warn-fg);
      border: 1px solid var(--status-warn-border);
    }
    .method-pill[data-method='DELETE'] {
      background: var(--status-error-bg);
      color: var(--status-error-fg);
      border: 1px solid var(--status-error-border);
    }
    .ep-path {
      font-size: 0.82rem;
      font-weight: 600;
      word-break: break-all;
    }
    .ep-summary {
      margin: 0;
      font-size: 0.8rem;
    }
    .ep-meta {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.45rem;
      font-size: 0.68rem;
    }
    .empty {
      margin: 1.5rem 0;
      text-align: center;
      font-size: 0.86rem;
    }
  `,
})
export class OpenApiModalComponent {
  @Input() open = false;
  @Output() close = new EventEmitter<void>();

  readonly docs = API_CONFIG.openApiDocs;
  readonly query = signal('');

  readonly filtered = computed(() => {
    const q = this.query().trim().toLowerCase();
    if (!q) {
      return OPENAPI_ENDPOINTS;
    }
    return OPENAPI_ENDPOINTS.filter(
      (ep) =>
        ep.path.toLowerCase().includes(q) ||
        ep.method.toLowerCase().includes(q) ||
        ep.service.toLowerCase().includes(q) ||
        ep.auth.toLowerCase().includes(q) ||
        ep.roles.toLowerCase().includes(q) ||
        ep.summary.toLowerCase().includes(q) ||
        (ep.idempotencyRequired && 'idempotency-key'.includes(q))
    );
  });

  @HostListener('document:keydown', ['$event'])
  onKeydown(event: KeyboardEvent): void {
    if (this.open && event.key === 'Escape') {
      event.preventDefault();
      this.close.emit();
    }
  }
}
