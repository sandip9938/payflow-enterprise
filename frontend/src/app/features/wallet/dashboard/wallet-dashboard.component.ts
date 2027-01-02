import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { KycProfile } from '../../../core/auth/auth.models';
import { AuthService } from '../../../core/auth/auth.service';
import { SkeletonComponent } from '../../../shared/components/skeleton/skeleton.component';
import { AccountSummary, CashflowDayPoint, LedgerStatementEntry, PaymentSummary } from '../models/wallet.models';
import { VirtualCardComponent } from '../components/virtual-card.component';
import { CashflowChartComponent } from '../components/cashflow-chart.component';
import { build7DayCashflow, computeDailyOutgoingUsed, formatInrParts } from '../services/fee-preview.util';
import { WalletService } from '../services/wallet.service';

@Component({
  selector: 'pf-wallet-dashboard',
  standalone: true,
  imports: [RouterLink, VirtualCardComponent, CashflowChartComponent, SkeletonComponent],
  template: `
    <div class="dash">
      <section class="top-grid">
        <article class="glass-card hero-balance">
          <div class="hero-top">
            <div class="badges">
              <span class="pill pill-accent mono">{{ kyc()?.tier ?? 'TIER_0' }}</span>
              @if (primaryAccount(); as acct) {
                <span
                  class="pill mono"
                  [class.pill-success]="acct.status === 'ACTIVE'"
                  [class.pill-warn]="acct.status === 'FROZEN'"
                  [class.pill-error]="acct.status === 'CLOSED'"
                >
                  {{ acct.status }}
                </span>
              }
            </div>
            <button type="button" class="btn btn-ghost refresh-btn" (click)="loadAll()" [disabled]="loading()">
              {{ loading() ? 'Syncing…' : '↻ Refresh' }}
            </button>
          </div>

          <p class="balance-label muted">Available Wallet Balance ({{ primaryAccount()?.currency || 'INR' }})</p>
          @if (loading() && !primaryAccount()) {
            <pf-skeleton variant="card" label="Loading wallet balance" />
          } @else {
            <div class="balance-figure mono">
              <span class="currency">₹</span>{{ balanceParts().whole }}<span class="frac">.{{ balanceParts().frac }}</span>
            </div>

            <p class="acct-meta mono subtle">
              {{ primaryAccount()?.accountNumber || 'Provisioning wallet…' }}
              @if (accounts().length > 1) {
                <span> · {{ accounts().length }} accounts</span>
              }
            </p>
          }

          <div class="quick-actions">
            <a routerLink="/app/transfers" [queryParams]="{ tab: 'transfer' }" class="qa-tile">
              <span class="qa-icon">↗</span>
              <span class="qa-label">Send P2P</span>
            </a>
            <a routerLink="/app/transfers" [queryParams]="{ tab: 'deposit' }" class="qa-tile">
              <span class="qa-icon">+</span>
              <span class="qa-label">Top-Up</span>
            </a>
            <a routerLink="/app/wallets" class="qa-tile">
              <span class="qa-icon">≡</span>
              <span class="qa-label">Statement</span>
            </a>
            <a routerLink="/app/me" class="qa-tile">
              <span class="qa-icon">◈</span>
              <span class="qa-label">KYC Tier</span>
            </a>
          </div>
        </article>

        <pf-virtual-card
          [account]="primaryAccount()"
          [holderName]="authService.currentUser()?.fullName || ''"
          [kycTier]="kyc()?.tier ?? 'TIER_0'"
        />
      </section>

      <section class="mid-grid">
        <article class="glass-card panel">
          <pf-cashflow-chart [data]="cashflowPoints()" />
        </article>

        <article class="glass-card panel velocity-card">
          <span class="pill pill-warn mono">RISK GUARD</span>
          <h3>Daily Velocity &amp; Limits</h3>
          <p class="muted desc">Rolling 24-hour outgoing P2P transfer spend against your KYC tier cap.</p>

          <div class="meter-row mono">
            <span>₹{{ dailyUsed().toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }} used</span>
            <span>₹{{ dailyLimit().toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }} cap</span>
          </div>
          <div class="meter-track" role="progressbar" [attr.aria-valuenow]="dailyPct()" aria-valuemin="0" aria-valuemax="100">
            <div class="meter-fill" [style.width.%]="dailyPct()" [class.high]="dailyPct() >= 80"></div>
          </div>

          <div class="cap-list mono">
            <div class="cap-row">
              <span class="muted">Per-tx cap</span>
              <strong>₹{{ perTxCap().toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 }) }}</strong>
            </div>
            <div class="cap-row">
              <span class="muted">Burst velocity rule</span>
              <strong>5 transfers / 60s</strong>
            </div>
            <div class="cap-row">
              <span class="muted">Precision model</span>
              <strong>NUMERIC(19, 4)</strong>
            </div>
          </div>
        </article>
      </section>

      <section class="glass-card panel">
        <div class="activity-head">
          <div>
            <span class="pill mono">IMMUTABLE LEDGER</span>
            <h3>Recent Activity</h3>
          </div>
          <a routerLink="/app/wallets" class="btn btn-ghost small-btn">Full Statement →</a>
        </div>

        @if (loading() && recentEntries().length === 0) {
          <pf-skeleton variant="table" [rows]="4" label="Loading recent ledger activity" />
        } @else if (recentEntries().length === 0) {
          <p class="muted empty">No ledger entries yet. Use Top-Up to fund your wallet.</p>
        } @else {
          <div class="tx-list">
            @for (entry of recentEntries(); track entry.id) {
              <div class="tx-row">
                <div class="tx-left">
                  <span
                    class="dir-pill mono"
                    [class.credit]="entry.direction === 'CREDIT'"
                    [class.debit]="entry.direction === 'DEBIT'"
                  >
                    {{ entry.direction }}
                  </span>
                  <div class="tx-meta">
                    <strong>{{ entry.txType.replaceAll('_', ' ') }}</strong>
                    <span class="mono subtle small-text">{{ entry.referenceCode }}</span>
                  </div>
                </div>
                <div class="tx-right mono">
                  <strong [class.in]="entry.direction === 'CREDIT'" [class.out]="entry.direction === 'DEBIT'">
                    {{ entry.direction === 'CREDIT' ? '+' : '-' }}₹{{ formatAmt(entry.amount) }}
                  </strong>
                  <span class="subtle small-text">Bal: ₹{{ formatAmt(entry.balanceAfter) }}</span>
                </div>
              </div>
            }
          </div>
        }
      </section>
    </div>
  `,
  styles: `
    .dash {
      display: flex;
      flex-direction: column;
      gap: 1.25rem;
    }
    .top-grid {
      display: grid;
      grid-template-columns: minmax(0, 1.35fr) minmax(290px, 1fr);
      gap: 1.25rem;
      align-items: stretch;
    }
    .mid-grid {
      display: grid;
      grid-template-columns: minmax(0, 1.55fr) minmax(260px, 1fr);
      gap: 1.25rem;
    }
    .hero-balance,
    .panel {
      padding: 1.45rem 1.5rem;
    }
    .hero-top,
    .activity-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
    }
    .badges {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }
    .refresh-btn,
    .small-btn {
      padding: 0.36rem 0.72rem;
      font-size: 0.76rem;
    }
    .balance-label {
      margin: 1rem 0 0.2rem;
      font-size: 0.84rem;
    }
    .balance-figure {
      font-size: clamp(2rem, 4.2vw, 2.85rem);
      font-weight: 700;
      letter-spacing: -0.03em;
      line-height: 1.1;
    }
    .currency {
      color: var(--accent-secondary);
      margin-right: 0.15rem;
    }
    .frac {
      font-size: 0.56em;
      color: var(--text-muted);
      font-weight: 600;
    }
    .acct-meta {
      margin: 0.45rem 0 1.25rem;
      font-size: 0.78rem;
    }
    .quick-actions {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 0.65rem;
    }
    .qa-tile {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 0.3rem;
      padding: 0.72rem 0.45rem;
      border-radius: var(--radius-md);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      transition: transform 140ms ease, border-color 160ms ease, background-color 160ms ease;
    }
    .qa-tile:hover {
      transform: translateY(-2px);
      background: var(--bg-hover);
      border-color: var(--glass-border-strong);
    }
    .qa-icon {
      font-size: 1.1rem;
      color: var(--accent-primary);
      font-weight: 700;
    }
    .qa-label {
      font-size: 0.76rem;
      font-weight: 600;
    }
    .velocity-card h3,
    .activity-head h3 {
      margin: 0.45rem 0 0.25rem;
      font-size: 1.05rem;
    }
    .desc {
      margin: 0 0 1rem;
      font-size: 0.82rem;
    }
    .meter-row {
      display: flex;
      justify-content: space-between;
      font-size: 0.74rem;
      margin-bottom: 0.4rem;
    }
    .meter-track {
      height: 10px;
      border-radius: 999px;
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      overflow: hidden;
      margin-bottom: 1.15rem;
    }
    .meter-fill {
      height: 100%;
      border-radius: 999px;
      background: var(--accent-gradient);
      transition: width 320ms ease;
    }
    .meter-fill.high {
      background: linear-gradient(90deg, #f59e0b 0%, #f43f5e 100%);
    }
    .cap-list {
      display: flex;
      flex-direction: column;
      gap: 0.55rem;
      font-size: 0.78rem;
    }
    .cap-row {
      display: flex;
      justify-content: space-between;
      padding-bottom: 0.5rem;
      border-bottom: 1px solid var(--glass-border);
    }
    .cap-row:last-child {
      border-bottom: 0;
      padding-bottom: 0;
    }
    .tx-list {
      margin-top: 0.9rem;
      display: flex;
      flex-direction: column;
    }
    .tx-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      padding: 0.75rem 0;
      border-bottom: 1px solid var(--glass-border);
    }
    .tx-row:last-child {
      border-bottom: 0;
      padding-bottom: 0;
    }
    .tx-left {
      display: flex;
      align-items: center;
      gap: 0.75rem;
      min-width: 0;
    }
    .tx-meta,
    .tx-right {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
    }
    .tx-right {
      text-align: right;
      flex-shrink: 0;
    }
    .dir-pill {
      padding: 0.2rem 0.5rem;
      border-radius: 6px;
      font-size: 0.66rem;
      font-weight: 700;
    }
    .dir-pill.credit {
      background: var(--status-success-bg);
      color: var(--status-success-fg);
      border: 1px solid var(--status-success-border);
    }
    .dir-pill.debit {
      background: var(--status-error-bg);
      color: var(--status-error-fg);
      border: 1px solid var(--status-error-border);
    }
    .in {
      color: var(--status-success-fg);
    }
    .out {
      color: var(--status-error-fg);
    }
    .small-text {
      font-size: 0.72rem;
    }
    .empty {
      margin: 1rem 0 0;
      font-size: 0.87rem;
    }
    @media (max-width: 960px) {
      .top-grid,
      .mid-grid {
        grid-template-columns: 1fr;
      }
      .quick-actions {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
  `,
})
export class WalletDashboardComponent implements OnInit {
  readonly authService = inject(AuthService);
  private readonly walletService = inject(WalletService);

  readonly loading = signal(false);
  readonly accounts = signal<AccountSummary[]>([]);
  readonly kyc = signal<KycProfile | null>(null);
  readonly entries = signal<LedgerStatementEntry[]>([]);
  readonly recentPayments24h = signal<PaymentSummary[]>([]);

  readonly primaryAccount = computed<AccountSummary | null>(() => {
    const list = this.accounts();
    return list.find((a) => a.accountType === 'PERSONAL') ?? (list.length > 0 ? list[0] : null);
  });

  readonly balanceParts = computed(() => formatInrParts(this.primaryAccount()?.balance));

  readonly cashflowPoints = computed<CashflowDayPoint[]>(() =>
    build7DayCashflow(this.entries())
  );

  readonly recentEntries = computed(() => this.entries().slice(0, 6));

  readonly dailyUsed = computed(() =>
    computeDailyOutgoingUsed(
      this.recentPayments24h(),
      this.authService.currentUser()?.id,
      this.primaryAccount()?.currency
    )
  );

  readonly dailyLimit = computed(() => Number(this.kyc()?.limits.maxDailyTransfer ?? 2000));
  readonly perTxCap = computed(() => Number(this.kyc()?.limits.maxSingleTransaction ?? 1000));

  readonly dailyPct = computed(() => {
    const limit = this.dailyLimit();
    if (limit <= 0) {
      return 0;
    }
    return Math.min(100, Math.round((this.dailyUsed() / limit) * 100));
  });

  ngOnInit(): void {
    this.loadAll();
  }

  loadAll(): void {
    this.loading.set(true);
    this.authService.loadMyKyc().subscribe({
      next: (profile) => this.kyc.set(profile),
      error: () => {},
    });

    this.walletService.listAccounts().subscribe({
      next: (accts) => {
        this.accounts.set(accts);
        const primary = accts.find((a) => a.accountType === 'PERSONAL') ?? accts[0];
        if (primary) {
          const sevenDaysAgo = new Date(Date.now() - 7 * 86_400_000).toISOString();
          this.walletService.getAccountLedger(primary.id, { from: sevenDaysAgo, size: 100 }).subscribe({
            next: (page) => {
              this.entries.set(page.content);
              this.loading.set(false);
            },
            error: () => this.loading.set(false),
          });
          const dayAgo = new Date(Date.now() - 86_400_000).toISOString();
          this.walletService
            .listPayments({ accountId: primary.id, paymentType: 'P2P_TRANSFER', from: dayAgo, size: 100 })
            .subscribe({
              next: (page) => this.recentPayments24h.set(page.content),
              error: () => {},
            });
        } else {
          this.loading.set(false);
        }
      },
      error: () => this.loading.set(false),
    });
  }

  formatAmt(raw: number | string): string {
    return Number(raw ?? 0).toLocaleString('en-IN', {
      minimumFractionDigits: 2,
      maximumFractionDigits: 4,
    });
  }
}
