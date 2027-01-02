import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { combineLatest } from 'rxjs';
import {
  PagedResponse,
  PaymentStatus,
  PaymentSummary,
  PaymentType,
} from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { LedgerStatementComponent } from './ledger-statement.component';
import { PaymentDetailModalComponent } from './payment-detail-modal.component';
import { paymentStatusBadgeClass } from './payments.utils';

type PaymentsTab = 'payments' | 'ledger';

@Component({
  selector: 'pf-payments-page',
  standalone: true,
  imports: [FormsModule, LedgerStatementComponent, PaymentDetailModalComponent, SkeletonComponent],
  template: `
    <div class="page-wrap">
      <section class="glass-card header-bar">
        <div>
          <span class="pill pill-accent mono">HISTORY &amp; STATEMENTS</span>
          <h2>Payments &amp; Double-Entry Ledger</h2>
          <p class="muted subtitle">
            Inspect every payment's state machine progression, linked journal ID, and append-only ledger statement with CSV export.
          </p>
        </div>
      </section>

      <div class="tab-bar" role="tablist" aria-label="Payments and ledger views">
        <button
          type="button"
          role="tab"
          class="tab-btn"
          [class.active]="activeTab() === 'payments'"
          (click)="activeTab.set('payments')"
        >
          Payment History
        </button>
        <button
          type="button"
          role="tab"
          class="tab-btn"
          [class.active]="activeTab() === 'ledger'"
          (click)="activeTab.set('ledger')"
        >
          Ledger Statement
        </button>
      </div>

      @if (activeTab() === 'payments') {
        <section class="glass-card card">
          <form class="filters" (ngSubmit)="loadPayments(0)">
            <div class="field grow">
              <label for="pm-search">Search Reference / ID / Journal</label>
              <input
                id="pm-search"
                name="search"
                type="text"
                class="mono"
                [ngModel]="searchTerm()"
                (ngModelChange)="searchTerm.set($event)"
                placeholder="Filter current page..."
              />
            </div>
            <div class="field">
              <label for="pm-status">Status</label>
              <select id="pm-status" name="status" [(ngModel)]="statusFilter">
                <option value="">All Statuses</option>
                <option value="SUCCEEDED">SUCCEEDED</option>
                <option value="FAILED">FAILED</option>
                <option value="PARTIALLY_REFUNDED">PARTIALLY_REFUNDED</option>
                <option value="REFUNDED">REFUNDED</option>
                <option value="REVERSED">REVERSED</option>
                <option value="PROCESSING">PROCESSING</option>
                <option value="PENDING">PENDING</option>
              </select>
            </div>
            <div class="field">
              <label for="pm-type">Type</label>
              <select id="pm-type" name="paymentType" [(ngModel)]="typeFilter">
                <option value="">All Types</option>
                <option value="DEPOSIT">DEPOSIT</option>
                <option value="P2P_TRANSFER">P2P_TRANSFER</option>
                <option value="MERCHANT_PAYMENT">MERCHANT_PAYMENT</option>
                <option value="REFUND">REFUND</option>
                <option value="REVERSAL">REVERSAL</option>
              </select>
            </div>
            <button type="submit" class="btn btn-primary filter-btn" [disabled]="loading()">
              {{ loading() ? 'Loading…' : 'Filter' }}
            </button>
          </form>

          @if (loading() && filteredPayments().length === 0) {
            <pf-skeleton variant="table" [rows]="5" label="Loading payments history" />
          } @else if (filteredPayments().length === 0) {
            <p class="muted empty">No payments match the current filter.</p>
          } @else {
            <div class="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Created</th>
                    <th>Reference</th>
                    <th>Type</th>
                    <th>Status</th>
                    <th class="num">Amount</th>
                    <th class="num">Fee</th>
                  </tr>
                </thead>
                <tbody class="mono">
                  @for (p of filteredPayments(); track p.id) {
                    <tr class="clickable-row" (click)="openDetail(p)" tabindex="0" (keydown.enter)="openDetail(p)">
                      <td class="nowrap">{{ p.createdAt }}</td>
                      <td class="break">{{ p.externalRef }}</td>
                      <td>{{ p.paymentType }}</td>
                      <td>
                        <span class="pill" [class]="statusBadge(p.status)">{{ p.status }}</span>
                      </td>
                      <td class="num">{{ p.currency }} {{ p.amount }}</td>
                      <td class="num">{{ p.currency }} {{ p.feeAmount }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>

            @if (pageMeta(); as p) {
              <div class="pager mono">
                <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} payments</span>
                <div class="pager-btns">
                  <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasPrevious || loading()" (click)="loadPayments(p.page - 1)">
                    ← Prev
                  </button>
                  <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasNext || loading()" (click)="loadPayments(p.page + 1)">
                    Next →
                  </button>
                </div>
              </div>
            }
          }
        </section>
      } @else {
        <pf-ledger-statement />
      }
    </div>

    <pf-payment-detail-modal
      [payment]="selectedPayment()"
      [loading]="detailLoading()"
      (close)="closeDetail()"
    />
  `,
  styles: `
    .page-wrap {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .header-bar {
      padding: 1.4rem 1.5rem;
    }
    .header-bar h2 {
      margin: 0.45rem 0 0.25rem;
      font-size: 1.4rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.86rem;
      max-width: 60ch;
    }
    .tab-bar {
      display: inline-flex;
      align-self: flex-start;
      padding: 0.25rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      gap: 0.25rem;
    }
    .tab-btn {
      padding: 0.45rem 1rem;
      border-radius: var(--radius-pill);
      border: 0;
      background: transparent;
      color: var(--text-secondary);
      font-weight: 600;
      font-size: 0.84rem;
      cursor: pointer;
    }
    .tab-btn.active {
      background: var(--accent-soft);
      color: var(--text-primary);
    }
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    .filters {
      display: flex;
      flex-wrap: wrap;
      gap: 0.65rem;
      align-items: end;
    }
    .grow {
      flex: 1;
      min-width: 220px;
    }
    .filter-btn {
      height: 41px;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.78rem;
    }
    th,
    td {
      text-align: left;
      padding: 0.62rem 0.7rem;
      border-bottom: 1px solid var(--glass-border);
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .clickable-row {
      cursor: pointer;
      transition: background-color 140ms ease;
    }
    .clickable-row:hover {
      background: var(--bg-hover);
    }
    .num {
      text-align: right;
      white-space: nowrap;
    }
    .nowrap {
      white-space: nowrap;
    }
    .break {
      word-break: break-all;
    }
    .pager {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.6rem;
    }
    .pager-btns {
      display: flex;
      gap: 0.4rem;
    }
    .xs-btn {
      padding: 0.28rem 0.58rem;
      font-size: 0.7rem;
    }
    .small {
      font-size: 0.72rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class PaymentsPageComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly walletService = inject(WalletService);

  statusFilter: PaymentStatus | '' = '';
  typeFilter: PaymentType | '' = '';

  readonly activeTab = signal<PaymentsTab>('payments');
  readonly searchTerm = signal('');
  readonly loading = signal(false);
  readonly detailLoading = signal(false);
  readonly payments = signal<PaymentSummary[]>([]);
  readonly pageMeta = signal<PagedResponse<PaymentSummary> | null>(null);
  readonly selectedPayment = signal<PaymentSummary | null>(null);

  readonly filteredPayments = computed(() => {
    const q = this.searchTerm().trim().toLowerCase();
    if (!q) {
      return this.payments();
    }
    return this.payments().filter(
      (p) =>
        p.externalRef.toLowerCase().includes(q) ||
        p.id.toLowerCase().includes(q) ||
        (p.journalId ?? '').toLowerCase().includes(q) ||
        p.paymentType.toLowerCase().includes(q)
    );
  });

  ngOnInit(): void {
    combineLatest([this.route.data, this.route.queryParamMap])
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(([data, params]) => {
        const tab = params.get('tab');
        if (tab === 'ledger' || tab === 'payments') {
          this.activeTab.set(tab);
        } else {
          this.activeTab.set(data['defaultTab'] === 'ledger' ? 'ledger' : 'payments');
        }
      });
    this.loadPayments(0);
  }

  statusBadge(status: PaymentStatus): string {
    return paymentStatusBadgeClass(status);
  }

  loadPayments(page: number): void {
    this.loading.set(true);
    this.walletService
      .listPayments({
        status: this.statusFilter || undefined,
        paymentType: this.typeFilter || undefined,
        page,
        size: 20,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.payments.set(res.content);
          this.pageMeta.set(res);
        },
        error: () => this.loading.set(false),
      });
  }

  openDetail(row: PaymentSummary): void {
    this.selectedPayment.set(row);
    this.detailLoading.set(true);
    this.walletService.getPayment(row.id).subscribe({
      next: (fresh) => {
        if (this.selectedPayment()?.id !== row.id) {
          return;
        }
        this.detailLoading.set(false);
        this.selectedPayment.set(fresh);
      },
      error: () => {
        if (this.selectedPayment()?.id !== row.id) {
          return;
        }
        this.detailLoading.set(false);
      },
    });
  }

  closeDetail(): void {
    this.selectedPayment.set(null);
    this.detailLoading.set(false);
  }
}
