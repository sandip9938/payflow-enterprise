import { Component, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject, signal } from '@angular/core';
import { paymentStatusBadgeClass } from '../payments/payments.utils';
import { PagedResponse, PaymentStatus, PaymentSummary } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { RefundResponse } from './models/merchant.models';
import { RefundModalComponent } from './refund-modal.component';
import { computeFeeDisplayFromBps, computeNetAmountFormatted } from './services/merchant-fee.util';

const RESERVED_OR_SUCCEEDED_REFUND_STATUSES = new Set<PaymentStatus>([
  'INITIATED',
  'PENDING',
  'PROCESSING',
  'SUCCEEDED',
]);

@Component({
  selector: 'pf-merchant-payments',
  standalone: true,
  imports: [RefundModalComponent, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">S2S CHECKOUT LEDGER</span>
          <h3>Merchant Payments &amp; Refunds</h3>
          <p class="muted subtitle">
            Shows gross checkout amount, platform fee (<code class="mono">ROUND_HALF_EVEN</code>), net settled amount, and remaining refundable balance.
          </p>
        </div>
        <button type="button" class="btn btn-ghost" (click)="load(0)" [disabled]="loading()">
          {{ loading() ? 'Refreshing…' : '↻ Refresh' }}
        </button>
      </div>

      @if (loading() && payments().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading merchant payments" />
      } @else if (payments().length === 0) {
        <p class="muted empty">No S2S merchant checkout payments found yet.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>External Ref</th>
                <th class="num">Gross</th>
                <th class="num">Platform Fee</th>
                <th class="num">Net</th>
                <th class="num">Refundable</th>
                <th>Status</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (p of payments(); track p.id) {
                <tr>
                  <td class="break">{{ p.externalRef }}</td>
                  <td class="num">{{ p.currency }} {{ p.amount }}</td>
                  <td class="num">{{ p.currency }} {{ feeDisplay(p) }}</td>
                  <td class="num strong">{{ p.currency }} {{ netDisplay(p) }}</td>
                  <td class="num">{{ p.currency }} {{ remainingFor(p).toFixed(4) }}</td>
                  <td>
                    <span class="pill" [class]="statusBadge(p.status)">{{ p.status }}</span>
                  </td>
                  <td>
                    @if (canRefund(p)) {
                      <button
                        type="button"
                        class="btn btn-danger xs-btn"
                        (click)="openRefund(p)"
                      >
                        Refund
                      </button>
                    } @else {
                      <span class="subtle small">—</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>

        @if (pageMeta(); as meta) {
          <div class="pager mono">
            <span class="subtle small">Page {{ meta.page + 1 }} of {{ meta.totalPages || 1 }} · {{ meta.totalElements }} payments</span>
            <div class="pager-btns">
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!meta.hasPrevious || loading()" (click)="load(meta.page - 1)">
                ← Prev
              </button>
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!meta.hasNext || loading()" (click)="load(meta.page + 1)">
                Next →
              </button>
            </div>
          </div>
        }
      }
    </section>

    <pf-refund-modal
      [payment]="refundTarget()"
      [remainingRefundable]="refundTarget() ? remainingFor(refundTarget()!) : 0"
      (close)="refundTarget.set(null)"
      (refunded)="onRefunded($event)"
    />
  `,
  styles: `
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    .card-head {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
    }
    h3 {
      margin: 0.45rem 0 0.2rem;
      font-size: 1.15rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.84rem;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.77rem;
    }
    th,
    td {
      text-align: left;
      padding: 0.62rem 0.7rem;
      border-bottom: 1px solid var(--glass-border);
      vertical-align: middle;
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .num {
      text-align: right;
      white-space: nowrap;
    }
    .strong {
      font-weight: 700;
    }
    .break {
      word-break: break-all;
    }
    .xs-btn {
      padding: 0.28rem 0.62rem;
      font-size: 0.72rem;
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
    .small {
      font-size: 0.72rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class MerchantPaymentsComponent implements OnChanges {
  @Input() merchantWalletId: string | null = null;
  @Input() feeBps = 0;
  @Output() balanceChanged = new EventEmitter<void>();

  private readonly walletService = inject(WalletService);

  readonly loading = signal(false);
  readonly payments = signal<PaymentSummary[]>([]);
  readonly pageMeta = signal<PagedResponse<PaymentSummary> | null>(null);
  readonly refundTarget = signal<PaymentSummary | null>(null);
  private readonly remainingMap = signal<Record<string, number>>({});

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['merchantWalletId'] && this.merchantWalletId) {
      this.load(0);
    }
  }

  load(page: number): void {
    if (!this.merchantWalletId) {
      return;
    }
    this.loading.set(true);
    this.walletService
      .listPayments({
        accountId: this.merchantWalletId,
        paymentType: 'MERCHANT_PAYMENT',
        page,
        size: 20,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.payments.set(res.content);
          this.pageMeta.set(res);
          this.hydrateRefundedTotals();
        },
        error: () => this.loading.set(false),
      });
  }

  statusBadge(status: PaymentStatus): string {
    return paymentStatusBadgeClass(status);
  }

  feeDisplay(p: PaymentSummary): string {
    if (p.feeAmount !== null && p.feeAmount !== undefined && Number(p.feeAmount) >= 0) {
      return Number(p.feeAmount).toFixed(4);
    }
    return computeFeeDisplayFromBps(p.amount, this.feeBps).fee;
  }

  netDisplay(p: PaymentSummary): string {
    return computeNetAmountFormatted(p.amount, this.feeDisplay(p));
  }

  remainingFor(p: PaymentSummary): number {
    if (p.status === 'REFUNDED' || p.status === 'REVERSED' || p.status === 'FAILED') {
      return 0;
    }
    const tracked = this.remainingMap()[p.id];
    if (tracked !== undefined) {
      return tracked;
    }
    return Number(p.amount || 0);
  }

  canRefund(p: PaymentSummary): boolean {
    return (
      (p.status === 'SUCCEEDED' || p.status === 'PARTIALLY_REFUNDED') &&
      this.remainingFor(p) > 0
    );
  }

  openRefund(p: PaymentSummary): void {
    this.refundTarget.set(p);
  }

  onRefunded(res: RefundResponse): void {
    this.refundTarget.set(null);
    const remaining = Math.max(0, Number(res.remainingRefundable ?? 0));
    this.remainingMap.update((map) => ({ ...map, [res.originalPaymentId]: remaining }));
    this.payments.update((list) =>
      list.map((p) =>
        p.id === res.originalPaymentId
          ? { ...p, status: res.originalPaymentStatus }
          : p
      )
    );
    this.balanceChanged.emit();
  }

  private hydrateRefundedTotals(): void {
    if (!this.merchantWalletId) {
      return;
    }
    this.walletService
      .listPayments({
        accountId: this.merchantWalletId,
        paymentType: 'REFUND',
        size: 100,
      })
      .subscribe({
        next: (refundPage) => {
          const refundedByOriginal: Record<string, number> = {};
          for (const ref of refundPage.content) {
            if (ref.originalPaymentId && RESERVED_OR_SUCCEEDED_REFUND_STATUSES.has(ref.status)) {
              refundedByOriginal[ref.originalPaymentId] =
                (refundedByOriginal[ref.originalPaymentId] ?? 0) + Number(ref.amount || 0);
            }
          }
          const nextMap: Record<string, number> = { ...this.remainingMap() };
          for (const p of this.payments()) {
            const refunded = refundedByOriginal[p.id];
            if (refunded !== undefined) {
              nextMap[p.id] = Math.max(0, Number((Number(p.amount) - refunded).toFixed(4)));
            }
          }
          this.remainingMap.set(nextMap);
        },
        error: () => {},
      });
  }
}
