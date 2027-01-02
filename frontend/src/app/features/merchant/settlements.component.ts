import { HttpErrorResponse } from '@angular/common/http';
import { Component, EventEmitter, Input, OnInit, Output, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { parseAmountToCents } from '../wallet/services/fee-preview.util';
import { IdempotencyKeyController } from '../wallet/services/idempotency-key.util';
import { MerchantSettlementResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';

const AMOUNT_PATTERN = /^\d+(?:\.\d{1,2})?$/;

@Component({
  selector: 'pf-settlements',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <section class="glass-card card">
      <div>
        <span class="pill mono">MERCHANT PAYOUTS</span>
        <h3>Settlement Payout Requests</h3>
        <p class="muted subtitle">
          Debits your merchant wallet atomically with an auto-generated UUID v4 <code class="mono">Idempotency-Key</code>. Admin approval moves payouts through <code class="mono">REQUESTED → APPROVED → PAID</code> (or <code class="mono">REJECTED</code> reversal).
        </p>
      </div>

      <div class="idem-bar mono">
        <div class="idem-left">
          <span class="subtle small">Idempotency-Key:</span>
          <code class="idem-key">{{ idemKey.key() }}</code>
        </div>
        <button type="button" class="btn btn-ghost xs-btn" (click)="regenerateKey()">Regenerate</button>
      </div>

      @if (serverError()) {
        <div class="error-box" role="alert">
          <strong class="mono small">{{ serverErrorTitle() }}</strong>
          <p>{{ serverError() }}</p>
        </div>
      }

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <div class="form-grid">
          <div class="field">
            <label for="stl-amount">Amount ({{ defaultCurrency }})</label>
            <input
              id="stl-amount"
              type="text"
              inputmode="decimal"
              class="mono"
              formControlName="amount"
              placeholder="100.00"
            />
            @if (form.controls.amount.touched && form.controls.amount.invalid) {
              <span class="field-error">Enter a positive amount (max 2 decimals).</span>
            }
          </div>

          <div class="field">
            <label for="stl-ref">Bank Reference (optional, max 128)</label>
            <input
              id="stl-ref"
              type="text"
              class="mono"
              maxlength="128"
              formControlName="bankReference"
              placeholder="HDFC-00012345"
            />
          </div>
        </div>

        <div>
          <button type="submit" class="btn btn-primary" [disabled]="submitting() || form.invalid">
            {{ submitting() ? 'Submitting Payout…' : 'Request Settlement Payout' }}
          </button>
        </div>
      </form>

      @if (settlements().length === 0 && !loading()) {
        <p class="muted empty">No settlement payouts requested yet.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Settlement ID</th>
                <th class="num">Amount</th>
                <th>Status</th>
                <th>Bank Ref</th>
                <th>Journal ID</th>
                <th>Updated</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (s of settlements(); track s.id) {
                <tr>
                  <td class="break">{{ s.id }}</td>
                  <td class="num">{{ s.currency }} {{ s.amount }}</td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-success]="s.status === 'PAID' || s.status === 'APPROVED'"
                      [class.pill-warn]="s.status === 'REQUESTED'"
                      [class.pill-error]="s.status === 'REJECTED'"
                    >
                      {{ s.status }}
                    </span>
                  </td>
                  <td>{{ s.bankReference || '—' }}</td>
                  <td class="break">{{ s.journalId || '—' }}</td>
                  <td class="nowrap">{{ s.updatedAt }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </section>
  `,
  styles: `
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.95rem;
    }
    h3 {
      margin: 0.45rem 0 0.2rem;
      font-size: 1.15rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.84rem;
    }
    .idem-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      padding: 0.55rem 0.75rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.7rem;
    }
    .idem-left {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.4rem;
      min-width: 0;
    }
    .idem-key {
      color: var(--accent-secondary);
      word-break: break-all;
    }
    .xs-btn {
      padding: 0.22rem 0.55rem;
      font-size: 0.68rem;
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
    form {
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
    }
    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 0.85rem;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.76rem;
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
    .break {
      word-break: break-all;
    }
    .nowrap {
      white-space: nowrap;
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
export class SettlementsComponent implements OnInit {
  @Input() defaultCurrency = 'INR';
  @Output() balanceChanged = new EventEmitter<void>();

  private readonly fb = inject(FormBuilder);
  private readonly merchantService = inject(MerchantService);
  private readonly toast = inject(ToastService);

  readonly idemKey = new IdempotencyKeyController();
  readonly loading = signal(false);
  readonly submitting = signal(false);
  readonly settlements = signal<MerchantSettlementResponse[]>([]);
  readonly serverError = signal<string | null>(null);
  readonly serverErrorTitle = signal('PAYOUT FAILED');

  readonly form = this.fb.nonNullable.group({
    amount: ['', [Validators.required, Validators.pattern(AMOUNT_PATTERN)]],
    bankReference: ['', [Validators.maxLength(128)]],
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.merchantService.listSettlements().subscribe({
      next: (list) => {
        this.loading.set(false);
        this.settlements.set(list);
      },
      error: () => this.loading.set(false),
    });
  }

  regenerateKey(): void {
    this.idemKey.regenerate();
    this.serverError.set(null);
  }

  submit(): void {
    this.serverError.set(null);
    const cents = parseAmountToCents(this.form.controls.amount.value);
    if (this.form.invalid || cents === null) {
      this.form.markAllAsTouched();
      return;
    }
    const raw = this.form.getRawValue();
    const bankRef = raw.bankReference.trim();
    const amount = cents / 100;
    const key = this.idemKey.recordAttempt(
      JSON.stringify({ amount, currency: this.defaultCurrency, bankRef })
    );

    this.submitting.set(true);
    this.merchantService
      .requestSettlement(
        {
          amount,
          currency: this.defaultCurrency,
          ...(bankRef ? { bankReference: bankRef } : {}),
        },
        key
      )
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          this.idemKey.markSucceeded();
          this.idemKey.regenerate();
          this.settlements.update((list) => [res, ...list.filter((s) => s.id !== res.id)]);
          this.form.reset({ amount: '', bankReference: '' });
          this.balanceChanged.emit();
          this.toast.show('success', 'Settlement Requested', `${res.currency} ${res.amount} queued.`);
        },
        error: (err: unknown) => {
          this.submitting.set(false);
          this.idemKey.markFailed();
          if (err instanceof HttpErrorResponse) {
            this.serverErrorTitle.set(
              err.error?.errorCode ? `${err.status} ${err.error.errorCode}` : `HTTP ${err.status}`
            );
            this.serverError.set(
              err.error?.detail || err.message || 'Settlement request could not be processed.'
            );
          } else {
            this.serverError.set('Settlement request could not be processed.');
          }
        },
      });
  }
}
