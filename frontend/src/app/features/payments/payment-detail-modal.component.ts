import { Component, EventEmitter, HostListener, Input, Output, computed, signal } from '@angular/core';
import { PaymentSummary } from '../wallet/models/wallet.models';
import { buildPaymentLifecycleSteps, paymentStatusBadgeClass } from './payments.utils';

@Component({
  selector: 'pf-payment-detail-modal',
  standalone: true,
  template: `
    @if (payment; as p) {
      <div class="backdrop" (click)="close.emit()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Payment Lifecycle Detail"
          (click)="$event.stopPropagation()"
        >
          <header class="modal-head">
            <div>
              <span class="pill mono" [class]="statusClass()">{{ p.status }}</span>
              <h3>Payment Lifecycle Detail</h3>
              <p class="muted mono small break">{{ p.externalRef }}</p>
            </div>
            <button type="button" class="btn btn-ghost close-btn" (click)="close.emit()" aria-label="Close payment detail">
              ✕
            </button>
          </header>

          @if (loading) {
            <p class="muted small mono">Refreshing latest state from payment-service…</p>
          }

          <div class="state-track" aria-label="Payment state machine progression">
            @for (step of steps(); track step.label; let last = $last) {
              <div class="step" [attr.data-state]="step.state">
                <span class="dot"></span>
                <span class="step-label mono">{{ step.label }}</span>
              </div>
              @if (!last) {
                <span class="connector" aria-hidden="true">→</span>
              }
            }
          </div>

          <div class="detail-grid mono">
            <div><span class="subtle small">Payment ID</span><strong class="break">{{ p.id }}</strong></div>
            <div><span class="subtle small">Type</span><strong>{{ p.paymentType }}</strong></div>
            <div><span class="subtle small">Amount</span><strong>{{ p.currency }} {{ p.amount }}</strong></div>
            <div><span class="subtle small">Fee</span><strong>{{ p.currency }} {{ p.feeAmount }}</strong></div>
            <div><span class="subtle small">Linked Journal ID</span><strong class="break">{{ p.journalId || '—' }}</strong></div>
            <div><span class="subtle small">Source Account</span><strong class="break">{{ p.sourceAccountId }}</strong></div>
            <div><span class="subtle small">Destination Account</span><strong class="break">{{ p.destinationAccountId }}</strong></div>
            <div><span class="subtle small">Created</span><strong>{{ p.createdAt }}</strong></div>
            <div><span class="subtle small">Updated</span><strong>{{ p.updatedAt }}</strong></div>
          </div>

          @if (p.failureReason) {
            <div class="failure-box">
              <strong class="mono small">FAILURE REASON</strong>
              <p>{{ p.failureReason }}</p>
            </div>
          }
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
      padding: 1rem;
      background: rgba(5, 8, 16, 0.64);
      backdrop-filter: blur(6px);
    }
    .modal {
      width: min(680px, 100%);
      max-height: 88vh;
      overflow-y: auto;
      padding: 1.45rem;
      display: flex;
      flex-direction: column;
      gap: 1.1rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .modal-head {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
    }
    .modal-head h3 {
      margin: 0.45rem 0 0.2rem;
      font-size: 1.2rem;
    }
    .modal-head p {
      margin: 0;
    }
    .close-btn {
      padding: 0.35rem 0.65rem;
    }
    .state-track {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.45rem;
      padding: 0.85rem;
      border-radius: var(--radius-md);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
    }
    .step {
      display: inline-flex;
      align-items: center;
      gap: 0.38rem;
      padding: 0.28rem 0.62rem;
      border-radius: var(--radius-pill);
      border: 1px solid var(--glass-border);
      font-size: 0.68rem;
      font-weight: 700;
      color: var(--text-muted);
    }
    .step .dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: var(--text-muted);
    }
    .step[data-state='done'] {
      background: var(--status-success-bg);
      border-color: var(--status-success-border);
      color: var(--status-success-fg);
    }
    .step[data-state='done'] .dot {
      background: var(--status-success-fg);
    }
    .step[data-state='current'] {
      background: var(--accent-soft);
      border-color: var(--accent-primary);
      color: var(--accent-primary);
    }
    .step[data-state='current'] .dot {
      background: var(--accent-primary);
    }
    .step[data-state='error'] {
      background: var(--status-error-bg);
      border-color: var(--status-error-border);
      color: var(--status-error-fg);
    }
    .step[data-state='error'] .dot {
      background: var(--status-error-fg);
    }
    .connector {
      color: var(--text-muted);
      font-size: 0.78rem;
    }
    .detail-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
      gap: 0.8rem;
      font-size: 0.78rem;
    }
    .detail-grid div {
      display: flex;
      flex-direction: column;
      gap: 0.16rem;
    }
    .small {
      font-size: 0.72rem;
    }
    .break {
      word-break: break-all;
    }
    .failure-box {
      padding: 0.75rem 0.9rem;
      border-radius: var(--radius-sm);
      background: var(--status-error-bg);
      border: 1px solid var(--status-error-border);
      color: var(--status-error-fg);
    }
    .failure-box p {
      margin: 0.3rem 0 0;
      font-size: 0.84rem;
    }
  `,
})
export class PaymentDetailModalComponent {
  private readonly paymentSig = signal<PaymentSummary | null>(null);

  @Input() set payment(value: PaymentSummary | null) {
    this.paymentSig.set(value);
  }
  get payment(): PaymentSummary | null {
    return this.paymentSig();
  }
  @Input() loading = false;
  @Output() close = new EventEmitter<void>();

  readonly steps = computed(() => {
    const p = this.paymentSig();
    return p ? buildPaymentLifecycleSteps(p.status) : [];
  });

  readonly statusClass = computed(() => {
    const p = this.paymentSig();
    return p ? paymentStatusBadgeClass(p.status) : 'pill-accent';
  });

  @HostListener('document:keydown', ['$event'])
  onKeydown(event: KeyboardEvent): void {
    if (this.paymentSig() && event.key === 'Escape') {
      event.preventDefault();
      this.close.emit();
    }
  }
}
