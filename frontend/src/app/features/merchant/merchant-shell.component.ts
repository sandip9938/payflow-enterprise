import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { AccountSummary } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { ApiKeysComponent } from './api-keys.component';
import { MerchantOnboardingModalComponent } from './merchant-onboarding-modal.component';
import { MerchantPaymentsComponent } from './merchant-payments.component';
import { MerchantResponse } from './models/merchant.models';
import { formatBpsLabel } from './services/merchant-fee.util';
import { MerchantService } from './services/merchant.service';
import { SettlementsComponent } from './settlements.component';
import { WebhooksComponent } from './webhooks.component';

type MerchantTab = 'payments' | 'api-keys' | 'webhooks' | 'settlements';

const MERCHANT_TABS: readonly { id: MerchantTab; label: string }[] = [
  { id: 'payments', label: 'Payments & Refunds' },
  { id: 'api-keys', label: 'API Keys' },
  { id: 'webhooks', label: 'Webhooks' },
  { id: 'settlements', label: 'Settlements' },
];

@Component({
  selector: 'pf-merchant-shell',
  standalone: true,
  imports: [
    MerchantOnboardingModalComponent,
    MerchantPaymentsComponent,
    ApiKeysComponent,
    WebhooksComponent,
    SettlementsComponent,
    SkeletonComponent,
  ],
  template: `
    <div class="mrc-wrap">
      @if (loading()) {
        <section class="glass-card loading-card">
          <pf-skeleton variant="card" label="Loading merchant workspace" />
          <pf-skeleton variant="table" [rows]="3" label="Loading merchant data" />
        </section>
      } @else if (loadError()) {
        <section class="glass-card error-card" role="alert">
          <span class="pill pill-error mono">SERVICE UNAVAILABLE</span>
          <h3>Unable to load merchant profile</h3>
          <p class="muted">A temporary error occurred while contacting <code class="mono">merchant-service</code>. Please try again.</p>
          <button type="button" class="btn btn-primary" (click)="loadMerchant()">Retry</button>
        </section>
      } @else {
        @if (merchant(); as m) {
        <section class="glass-card header-bar">
          <div>
            <div class="badges">
              <span class="pill pill-accent mono">MERCHANT CONSOLE</span>
              <span
                class="pill mono"
                [class.pill-success]="m.status === 'ACTIVE'"
                [class.pill-warn]="m.status === 'PENDING'"
                [class.pill-error]="m.status === 'SUSPENDED'"
              >
                {{ m.status }}
              </span>
            </div>
            <h2>{{ m.businessName }}</h2>
            <p class="muted subtitle mono">
              {{ m.businessCategory }} · {{ m.defaultCurrency }} · Wallet: {{ merchantWallet()?.accountNumber || m.walletAccountId || 'Pending' }}
            </p>
          </div>
          <button type="button" class="btn btn-ghost" (click)="refreshWalletBalance()">
            ↻ Sync Balance
          </button>
        </section>

        <section class="kpi-grid">
          <article class="glass-card kpi">
            <span class="subtle small mono">MERCHANT WALLET BALANCE</span>
            <strong class="mono kpi-val">
              {{ merchantWallet()?.currency || m.defaultCurrency }} {{ balanceFormatted() }}
            </strong>
          </article>

          <article class="glass-card kpi">
            <span class="subtle small mono">CONFIGURED PLATFORM FEE</span>
            <strong class="mono kpi-val">{{ feeLabel() }}</strong>
            <span class="muted small">Applied using banker's rounding (ROUND_HALF_EVEN)</span>
          </article>

          <article class="glass-card kpi">
            <span class="subtle small mono">WEBHOOK DELIVERY SLA</span>
            <strong class="mono kpi-val">HMAC-SHA256</strong>
            <span class="muted small">Outbox retries with exponential backoff &amp; signed headers.</span>
          </article>
        </section>

        <div class="tab-bar" role="tablist" aria-label="Merchant console sections">
          @for (tab of tabs; track tab.id) {
            <button
              type="button"
              role="tab"
              class="tab-btn"
              [class.active]="activeTab() === tab.id"
              [attr.aria-selected]="activeTab() === tab.id"
              (click)="activeTab.set(tab.id)"
            >
              {{ tab.label }}
            </button>
          }
        </div>

        @switch (activeTab()) {
          @case ('payments') {
            <pf-merchant-payments
              [merchantWalletId]="m.walletAccountId"
              [feeBps]="m.feeBps"
              (balanceChanged)="refreshWalletBalance()"
            />
          }
          @case ('api-keys') {
            <pf-api-keys />
          }
          @case ('webhooks') {
            <pf-webhooks />
          }
          @case ('settlements') {
            <pf-settlements
              [defaultCurrency]="m.defaultCurrency"
              (balanceChanged)="refreshWalletBalance()"
            />
          }
        }
        } @else {
          <pf-merchant-onboarding-modal (onboarded)="handleOnboarded($event)" />
        }
      }
    </div>
  `,
  styles: `
    .mrc-wrap {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .loading-card {
      padding: 2rem;
      text-align: center;
      font-size: 0.86rem;
    }
    .error-card {
      padding: 2rem 1.5rem;
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: 0.7rem;
    }
    .error-card h3 {
      margin: 0;
      font-size: 1.2rem;
    }
    .error-card p {
      margin: 0;
      font-size: 0.9rem;
    }
    .header-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
      padding: 1.4rem 1.5rem;
    }
    .badges {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }
    .header-bar h2 {
      margin: 0.45rem 0 0.25rem;
      font-size: 1.4rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.8rem;
    }
    .kpi-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 1rem;
    }
    .kpi {
      padding: 1.25rem 1.35rem;
      display: flex;
      flex-direction: column;
      gap: 0.35rem;
    }
    .kpi-val {
      font-size: 1.3rem;
      letter-spacing: -0.02em;
    }
    .small {
      font-size: 0.72rem;
    }
    .tab-bar {
      display: flex;
      flex-wrap: wrap;
      align-self: flex-start;
      padding: 0.25rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      gap: 0.25rem;
    }
    .tab-btn {
      padding: 0.45rem 0.95rem;
      border-radius: var(--radius-pill);
      border: 0;
      background: transparent;
      color: var(--text-secondary);
      font-weight: 600;
      font-size: 0.82rem;
      cursor: pointer;
      white-space: nowrap;
    }
    .tab-btn.active {
      background: var(--accent-soft);
      color: var(--text-primary);
    }
    @media (max-width: 900px) {
      .kpi-grid {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class MerchantShellComponent implements OnInit {
  private readonly merchantService = inject(MerchantService);
  private readonly walletService = inject(WalletService);
  private readonly authService = inject(AuthService);

  readonly tabs = MERCHANT_TABS;
  readonly activeTab = signal<MerchantTab>('payments');
  readonly loading = signal(true);
  readonly loadError = signal(false);
  readonly merchant = signal<MerchantResponse | null>(null);
  readonly merchantWallet = signal<AccountSummary | null>(null);

  readonly feeLabel = computed(() => formatBpsLabel(this.merchant()?.feeBps ?? 0));
  readonly balanceFormatted = computed(() => {
    const raw = this.merchantWallet()?.balance;
    return raw !== undefined && raw !== null ? Number(raw).toFixed(4) : '0.0000';
  });

  ngOnInit(): void {
    this.loadMerchant();
  }

  loadMerchant(): void {
    this.loading.set(true);
    this.loadError.set(false);
    this.merchantService.getMyMerchant().subscribe({
      next: (m) => {
        this.merchant.set(m);
        this.loading.set(false);
        this.refreshWalletBalance();
      },
      error: (err: unknown) => {
        this.loading.set(false);
        if (err instanceof HttpErrorResponse && err.status === 404) {
          this.merchant.set(null);
        } else {
          this.loadError.set(true);
        }
      },
    });
  }

  handleOnboarded(m: MerchantResponse): void {
    this.merchant.set(m);
    // Refresh JWT claims so ROLE_MERCHANT is immediately reflected in frontend guards/UI
    this.authService.refresh().subscribe({
      next: () => this.refreshWalletBalance(),
      error: () => {
        this.authService.loadMe().subscribe({
          next: () => this.refreshWalletBalance(),
          error: () => this.refreshWalletBalance(),
        });
      },
    });
  }

  refreshWalletBalance(): void {
    const walletId = this.merchant()?.walletAccountId;
    if (!walletId) {
      return;
    }
    this.walletService.listAccounts().subscribe({
      next: (accounts) => {
        const match = accounts.find((a) => a.id === walletId) ?? null;
        this.merchantWallet.set(match);
      },
      error: () => {},
    });
  }
}
