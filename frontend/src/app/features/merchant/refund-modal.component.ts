import { HttpErrorResponse } from '@angular/common/http';
import { Component, EventEmitter, HostListener, Input, Output, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { PaymentSummary } from '../wallet/models/wallet.models';
import { IdempotencyKeyController } from '../wallet/services/idempotency-key.util';
import { RefundResponse } from './models/merchant.models';
import { validateRefundAmount } from './services/merchant-fee.util';
import { MerchantService } from './services/merchant.service';

@Component({
  selector: 'pf-refund-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    @if (payment; as p) {
      <div class="backdrop" (click)="close.emit()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Issue Full or Partial Refund"
          (click)="$event.stopPropagation()"
        >
          <header class="modal-head">
            <div>
              <span class="pill pill-warn mono">COMPENSATING JOURNAL REFUND</span>
              <h3>Refund Payment</h3>
              <p class="muted mono small break">{{ p.externalRef }}</p>
            </div>
            <button type="button" class="btn btn-ghost close-btn" (click)="close.emit()" aria-label="Close refund modal">
              ✕
            </button>
          </header>

          <div class="summary-grid mono">
            <div><span class="subtle small">Gross Amount</span><strong>{{ p.currency }} {{ p.amount }}</strong></div>
            <div><span class="subtle small">Remaining Refundable</span><strong>{{ p.currency }} {{ remainingRefundable.toFixed(4) }}</strong></div>
          </div>

          <div class="idem-bar mono">
            <div class="idem-left">
              <span class="subtle small">Idempotency-Key:</span>
              <code class="idem-key">{{ idemKey.key() }}</code>
            </div>
            <button type="button" class="btn btn-ghost xs-btn" (click)="regenerateKey()">
              Regenerate
            </button>
          </div>

          @if (payloadChanged()) {
            <p class="warn-note" role="alert">
              Payload modified since this key was submitted. Reusing this key will return RFC 7807 <strong>409 IDEMPOTENCY_KEY_REUSED</strong> — click <strong>Regenerate</strong> for a new key.
            </p>
          }

          @if (serverError()) {
            <div class="error-box" role="alert">
              <strong class="mono small">{{ serverErrorTitle() }}</strong>
              <p>{{ serverError() }}</p>
            </div>
          }

          <form (ngSubmit)="submit()" novalidate>
            <div class="field">
              <div class="label-row">
                <label for="ref-amount">Refund Amount ({{ p.currency }})</label>
                <button type="button" class="link-btn mono" (click)="fillFullAmount()">
                  Full Amount ({{ remainingRefundable.toFixed(2) }})
                </button>
              </div>
              <input
                id="ref-amount"
                name="amount"
                type="text"
                inputmode="decimal"
                class="mono"
                [ngModel]="amountInput()"
                (ngModelChange)="amountInput.set($event)"
                placeholder="50.00"
              />
              @if (touched() && !validation().valid) {
                <span class="field-error">{{ validation().error }}</span>
              }
            </div>

            <div class="field">
              <label for="ref-reason">Reason (optional, max 500 chars)</label>
              <textarea
                id="ref-reason"
                name="reason"
                rows="3"
                maxlength="500"
                [ngModel]="reasonInput()"
                (ngModelChange)="reasonInput.set($event)"
                placeholder="Customer returned item"
              ></textarea>
            </div>

            <div class="modal-actions">
              <button type="button" class="btn btn-ghost" (click)="close.emit()">Cancel</button>
              <button type="submit" class="btn btn-danger" [disabled]="submitting() || !validation().valid">
                {{ submitting() ? 'Posting Reversal…' : 'Confirm Refund' }}
              </button>
            </div>
          </form>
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
      width: min(520px, 100%);
      padding: 1.4rem;
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .modal-head {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      gap: 0.75rem;
    }
    .modal-head h3 {
      margin: 0.45rem 0 0.15rem;
      font-size: 1.18rem;
    }
    .modal-head p {
      margin: 0;
    }
    .close-btn {
      padding: 0.32rem 0.62rem;
    }
    .summary-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.65rem;
      padding: 0.72rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.78rem;
    }
    .summary-grid div {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
    }
    .idem-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      font-size: 0.7rem;
      padding: 0.5rem 0.7rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
    }
    .idem-left {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.4rem;
      min-width: 0;
    }
    .xs-btn {
      padding: 0.22rem 0.55rem;
      font-size: 0.68rem;
    }
    .warn-note {
      margin: 0;
      padding: 0.62rem 0.8rem;
      border-radius: var(--radius-sm);
      background: var(--status-warn-bg);
      border: 1px solid var(--status-warn-border);
      color: var(--status-warn-fg);
      font-size: 0.8rem;
    }
    .idem-key {
      color: var(--accent-secondary);
      word-break: break-all;
    }
    .label-row {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }
    .link-btn {
      background: transparent;
      border: 0;
      padding: 0;
      color: var(--accent-primary);
      font-size: 0.72rem;
      font-weight: 600;
      cursor: pointer;
    }
    form {
      display: flex;
      flex-direction: column;
      gap: 0.85rem;
    }
    .error-box {
      padding: 0.68rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--status-error-bg);
      border: 1px solid var(--status-error-border);
      color: var(--status-error-fg);
    }
    .error-box p {
      margin: 0.25rem 0 0;
      font-size: 0.82rem;
    }
    .modal-actions {
      display: flex;
      justify-content: flex-end;
      gap: 0.6rem;
    }
    .small {
      font-size: 0.72rem;
    }
    .break {
      word-break: break-all;
    }
  `,
})
export class RefundModalComponent {
  private readonly paymentSig = signal<PaymentSummary | null>(null);
  private readonly remainingSig = signal<number>(0);

  @Input() set payment(value: PaymentSummary | null) {
    const prevId = this.paymentSig()?.id;
    this.paymentSig.set(value);
    if (value && value.id !== prevId) {
      this.idemKey.regenerate();
      this.amountInput.set('');
      this.reasonInput.set('');
      this.serverError.set(null);
      this.serverErrorTitle.set('REFUND FAILED');
      this.touched.set(false);
    }
  }
  get payment(): PaymentSummary | null {
    return this.paymentSig();
  }

  @Input() set remainingRefundable(value: number) {
    this.remainingSig.set(value);
  }
  get remainingRefundable(): number {
    return this.remainingSig();
  }

  @Output() close = new EventEmitter<void>();
  @Output() refunded = new EventEmitter<RefundResponse>();

  private readonly merchantService = inject(MerchantService);
  private readonly toast = inject(ToastService);

  readonly idemKey = new IdempotencyKeyController();
  readonly amountInput = signal('');
  readonly reasonInput = signal('');
  readonly touched = signal(false);
  readonly submitting = signal(false);
  readonly serverError = signal<string | null>(null);
  readonly serverErrorTitle = signal('REFUND FAILED');

  readonly validation = computed(() =>
    validateRefundAmount(this.amountInput(), this.remainingSig())
  );

  readonly payloadChanged = computed(() => {
    const p = this.paymentSig();
    const check = this.validation();
    if (!p || !check.valid || check.amount === null) {
      return false;
    }
    return this.idemKey.hasPayloadChangedSinceAttempt(
      JSON.stringify({ id: p.id, amt: check.amount, reason: this.reasonInput().trim() })
    );
  });

  regenerateKey(): void {
    this.idemKey.regenerate();
    this.serverError.set(null);
  }

  fillFullAmount(): void {
    this.amountInput.set(this.remainingSig().toFixed(2));
    this.touched.set(true);
  }

  submit(): void {
    this.touched.set(true);
    this.serverError.set(null);
    const p = this.paymentSig();
    const check = this.validation();
    if (!p || !check.valid || check.amount === null) {
      return;
    }
    const reason = this.reasonInput().trim();
    const key = this.idemKey.recordAttempt(JSON.stringify({ id: p.id, amt: check.amount, reason }));

    this.submitting.set(true);
    this.merchantService
      .refundPayment(
        p.id,
        {
          amount: check.amount,
          ...(reason ? { reason } : {}),
        },
        key
      )
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          this.idemKey.markSucceeded();
          this.toast.show(
            'success',
            'Refund Posted',
            `${res.currency} ${res.amount} refunded (${res.originalPaymentStatus}).`
          );
          this.refunded.emit(res);
        },
        error: (err: unknown) => {
          this.submitting.set(false);
          this.idemKey.markFailed();
          if (err instanceof HttpErrorResponse) {
            this.serverErrorTitle.set(
              err.error?.errorCode ? `${err.status} ${err.error.errorCode}` : `HTTP ${err.status}`
            );
            this.serverError.set(
              err.error?.detail || err.message || 'Refund request could not be processed.'
            );
          } else {
            this.serverError.set('Refund request could not be processed.');
          }
        },
      });
  }

  @HostListener('document:keydown', ['$event'])
  onKeydown(event: KeyboardEvent): void {
    if (this.paymentSig() && event.key === 'Escape') {
      event.preventDefault();
      this.close.emit();
    }
  }
}
