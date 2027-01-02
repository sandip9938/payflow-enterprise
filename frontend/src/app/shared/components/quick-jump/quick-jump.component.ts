import { Component, EventEmitter, HostListener, Input, Output, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { API_CONFIG } from '../../../core/config/api.config';

export interface QuickJumpItem {
  label: string;
  description: string;
  group: 'Navigation' | 'OpenAPI';
  route?: string;
  href?: string;
  badge?: string;
}

const DEFAULT_ITEMS: QuickJumpItem[] = [
  { label: 'Overview Website', description: 'Architecture & live capabilities', group: 'Navigation', route: '/' },
  { label: 'Sign In', description: 'Authenticate with JWT bearer token', group: 'Navigation', route: '/auth/login' },
  { label: 'Create Account', description: 'Register customer wallet (BCrypt 12)', group: 'Navigation', route: '/auth/register' },
  { label: 'Wallet Dashboard', description: 'Hero balance, virtual card, 7-day cashflow & risk guard', group: 'Navigation', route: '/app/dashboard', badge: 'USER' },
  { label: 'Session Profile (/me)', description: 'Email, roles, KYC tier & JWT expiry', group: 'Navigation', route: '/app/me' },
  { label: 'Payments & Ledger', description: 'Payment history, state machine modal & CSV statement', group: 'Navigation', route: '/app/payments', badge: 'USER' },
  { label: 'KYC & Tier Limits', description: 'Upgrade verification (last 4 only) & tier caps', group: 'Navigation', route: '/app/kyc', badge: 'KYC' },
  { label: 'Transfers & Deposits', description: 'Idempotent deposits & P2P transfers', group: 'Navigation', route: '/app/transfers', badge: 'USER' },
  { label: 'Merchant Console', description: 'API keys, S2S checkout, webhooks & payouts', group: 'Navigation', route: '/app/merchant', badge: 'MERCHANT' },
  { label: 'Admin Operations', description: 'KYC, accounts, risk alerts, audit & recon', group: 'Navigation', route: '/app/admin', badge: 'ADMIN' },
  ...API_CONFIG.openApiDocs.map((doc) => ({
    label: doc.label,
    description: `Swagger UI on :${doc.port}`,
    group: 'OpenAPI' as const,
    href: doc.url,
    badge: `${doc.port}`,
  })),
];

@Component({
  selector: 'pf-quick-jump',
  standalone: true,
  imports: [FormsModule],
  template: `
    @if (open) {
      <div class="backdrop" (click)="close.emit()">
        <div
          class="palette glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Quick Jump Command Palette"
          (click)="$event.stopPropagation()"
        >
          <div class="search-row">
            <span class="mono prefix">&gt;_</span>
            <input
              type="text"
              class="search-input"
              placeholder="Jump to a screen or OpenAPI spec..."
              [ngModel]="query()"
              (ngModelChange)="onQuery($event)"
              autofocus
            />
            <kbd class="kbd">ESC</kbd>
          </div>

          <ul class="results" role="listbox">
            @for (item of filteredItems(); track item.label; let idx = $index) {
              <li>
                <button
                  type="button"
                  class="result-item"
                  [class.active]="idx === selectedIndex()"
                  (mouseenter)="selectedIndex.set(idx)"
                  (click)="select(item)"
                >
                  <div class="text">
                    <span class="label">{{ item.label }}</span>
                    <span class="desc">{{ item.description }}</span>
                  </div>
                  @if (item.badge) {
                    <span class="pill mono">{{ item.badge }}</span>
                  }
                </button>
              </li>
            } @empty {
              <li class="empty muted">No matching routes or API docs.</li>
            }
          </ul>
        </div>
      </div>
    }
  `,
  styles: `
    .backdrop {
      position: fixed;
      inset: 0;
      z-index: 1000;
      display: flex;
      justify-content: center;
      align-items: flex-start;
      padding: 12vh 1rem 2rem;
      background: rgba(5, 8, 16, 0.58);
      backdrop-filter: blur(6px);
    }
    .palette {
      width: min(600px, 100%);
      overflow: hidden;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .search-row {
      display: flex;
      align-items: center;
      gap: 0.65rem;
      padding: 0.9rem 1rem;
      border-bottom: 1px solid var(--glass-border);
    }
    .prefix {
      color: var(--accent-primary);
      font-weight: 700;
    }
    .search-input {
      flex: 1;
      background: transparent;
      border: 0;
      font-size: 0.95rem;
      color: var(--text-primary);
      outline: none;
    }
    .kbd {
      font-family: var(--font-mono);
      font-size: 0.7rem;
      padding: 0.16rem 0.42rem;
      border-radius: 6px;
      border: 1px solid var(--glass-border);
      color: var(--text-muted);
    }
    .results {
      list-style: none;
      margin: 0;
      padding: 0.4rem;
      max-height: 360px;
      overflow-y: auto;
    }
    .result-item {
      width: 100%;
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      text-align: left;
      padding: 0.68rem 0.85rem;
      border: 0;
      border-radius: var(--radius-sm);
      background: transparent;
      cursor: pointer;
    }
    .result-item.active {
      background: var(--bg-hover);
    }
    .text {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
    }
    .label {
      font-size: 0.88rem;
      font-weight: 600;
    }
    .desc {
      font-size: 0.76rem;
      color: var(--text-secondary);
    }
    .empty {
      padding: 1.5rem;
      text-align: center;
      font-size: 0.86rem;
    }
  `,
})
export class QuickJumpComponent {
  @Input() open = false;
  @Output() close = new EventEmitter<void>();

  private readonly router = inject(Router);
  readonly query = signal('');
  readonly selectedIndex = signal(0);

  readonly filteredItems = computed(() => {
    const q = this.query().trim().toLowerCase();
    if (!q) {
      return DEFAULT_ITEMS;
    }
    return DEFAULT_ITEMS.filter(
      (item) =>
        item.label.toLowerCase().includes(q) ||
        item.description.toLowerCase().includes(q) ||
        item.group.toLowerCase().includes(q)
    );
  });

  onQuery(value: string): void {
    this.query.set(value);
    this.selectedIndex.set(0);
  }

  select(item: QuickJumpItem): void {
    this.query.set('');
    this.selectedIndex.set(0);
    this.close.emit();
    if (item.route) {
      void this.router.navigateByUrl(item.route);
    } else if (item.href) {
      window.open(item.href, '_blank', 'noopener,noreferrer');
    }
  }

  @HostListener('document:keydown', ['$event'])
  onKeydown(event: KeyboardEvent): void {
    if (!this.open) {
      return;
    }
    const items = this.filteredItems();
    if (event.key === 'Escape') {
      event.preventDefault();
      this.close.emit();
    } else if (event.key === 'ArrowDown' && items.length > 0) {
      event.preventDefault();
      this.selectedIndex.set((this.selectedIndex() + 1) % items.length);
    } else if (event.key === 'ArrowUp' && items.length > 0) {
      event.preventDefault();
      this.selectedIndex.set((this.selectedIndex() - 1 + items.length) % items.length);
    } else if (event.key === 'Enter' && items[this.selectedIndex()]) {
      event.preventDefault();
      this.select(items[this.selectedIndex()]);
    }
  }
}
