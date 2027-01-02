import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { KycProfile } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { API_CONFIG } from '../../core/config/api.config';
import { ToastService } from '../../core/ui/toast.service';

export type KycDocumentType = 'PASSPORT' | 'NATIONAL_ID' | 'DRIVERS_LICENSE' | 'TAX_ID';

export interface TierLimitRow {
  tier: 'TIER_0' | 'TIER_1' | 'TIER_2';
  label: string;
  singleTx: string;
  dailyTransfer: string;
  singleDeposit: string;
}

export const KYC_TIER_MATRIX: readonly TierLimitRow[] = [
  { tier: 'TIER_0', label: 'Unverified Starter', singleTx: '₹1,000.00', dailyTransfer: '₹2,000.00', singleDeposit: '₹5,000.00' },
  { tier: 'TIER_1', label: 'Basic Verified', singleTx: '₹25,000.00', dailyTransfer: '₹1,00,000.00', singleDeposit: '₹1,00,000.00' },
  { tier: 'TIER_2', label: 'Enhanced Verified', singleTx: '₹2,00,000.00', dailyTransfer: '₹10,00,000.00', singleDeposit: '₹5,00,000.00' },
];

export const LAST4_PATTERN = /^[A-Za-z0-9]{4}$/;

@Component({
  selector: 'pf-kyc-page',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <div class="kyc-wrap">
      <section class="glass-card header-bar">
        <div>
          <span class="pill pill-accent mono">COMPLIANCE &amp; TIER LIMITS</span>
          <h2>KYC Verification &amp; Upgrade</h2>
          <p class="muted subtitle">
            Submit only your document type and the <strong>last 4 alphanumeric characters</strong>. PayFlow never collects or stores raw government ID numbers.
          </p>
        </div>

        @if (profile(); as p) {
          <div class="status-cluster mono">
            <span class="pill pill-accent">{{ p.tier }}</span>
            <span
              class="pill"
              [class.pill-success]="p.status === 'APPROVED'"
              [class.pill-warn]="p.status === 'PENDING'"
              [class.pill-error]="p.status === 'REJECTED'"
            >
              {{ p.status || 'NOT_SUBMITTED' }}
            </span>
          </div>
        }
      </section>

      @if (profile(); as p) {
        <section class="glass-card card">
          <h3>Current Profile</h3>
          <div class="profile-grid mono">
            <div><span class="subtle small">Current Tier</span><strong>{{ p.tier }}</strong></div>
            <div><span class="subtle small">Verification Status</span><strong>{{ p.status || 'UNVERIFIED' }}</strong></div>
            <div>
              <span class="subtle small">Document</span>
              <strong>{{ p.documentType ? p.documentType + ' ••••' + p.documentLast4 : 'None on file' }}</strong>
            </div>
            <div><span class="subtle small">Single Tx Cap</span><strong>₹{{ p.limits.maxSingleTransaction.toLocaleString('en-IN') }}</strong></div>
            <div><span class="subtle small">Daily Transfer Cap</span><strong>₹{{ p.limits.maxDailyTransfer.toLocaleString('en-IN') }}</strong></div>
            <div><span class="subtle small">Single Deposit Cap</span><strong>₹{{ p.limits.maxSingleDeposit.toLocaleString('en-IN') }}</strong></div>
          </div>

          @if (p.status === 'REJECTED' && p.rejectionReason) {
            <div class="alert-box error">
              <strong class="mono small">PREVIOUS SUBMISSION REJECTED</strong>
              <p>{{ p.rejectionReason }}</p>
            </div>
          }
          @if (p.status === 'PENDING') {
            <div class="alert-box warn">
              <strong class="mono small">REVIEW IN PROGRESS</strong>
              <p>Your KYC submission is pending Admin compliance review. Submitting another request returns 409 Conflict.</p>
            </div>
          }
        </section>
      }

      <section class="glass-card card">
        <h3>Tier Limit Matrix</h3>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Tier</th>
                <th>Profile</th>
                <th class="num">Max Single Tx</th>
                <th class="num">Max Daily Transfer</th>
                <th class="num">Max Single Deposit</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (row of tierMatrix; track row.tier) {
                <tr [class.current-row]="profile()?.tier === row.tier">
                  <td>
                    <span class="pill" [class.pill-accent]="profile()?.tier === row.tier">{{ row.tier }}</span>
                  </td>
                  <td class="sans">{{ row.label }}</td>
                  <td class="num">{{ row.singleTx }}</td>
                  <td class="num">{{ row.dailyTransfer }}</td>
                  <td class="num">{{ row.singleDeposit }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>

      <section class="glass-card card">
        <h3>Submit KYC Upgrade Request</h3>
        <p class="muted subtitle">
          Privacy safeguard: enter only the last 4 alphanumeric characters of your document (never the full ID number).
        </p>

        @if (conflictError()) {
          <div class="alert-box error" role="alert">
            <strong class="mono small">409 CONFLICT</strong>
            <p>{{ conflictError() }}</p>
          </div>
        }

        <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
          <div class="form-grid">
            <div class="field">
              <label for="kyc-doc-type">Document Type</label>
              <select id="kyc-doc-type" formControlName="documentType">
                <option value="PASSPORT">PASSPORT</option>
                <option value="NATIONAL_ID">NATIONAL_ID</option>
                <option value="DRIVERS_LICENSE">DRIVERS_LICENSE</option>
                <option value="TAX_ID">TAX_ID</option>
              </select>
            </div>

            <div class="field">
              <label for="kyc-doc-last4">Last 4 Characters Only</label>
              <input
                id="kyc-doc-last4"
                type="text"
                class="mono"
                maxlength="4"
                autocomplete="off"
                formControlName="documentLast4"
                placeholder="4567"
              />
              @if (form.controls.documentLast4.touched && form.controls.documentLast4.invalid) {
                <span class="field-error">Enter exactly 4 alphanumeric characters (A-Z, 0-9).</span>
              }
            </div>
          </div>

          <div class="form-actions">
            <button type="submit" class="btn btn-primary" [disabled]="submitting() || form.invalid">
              {{ submitting() ? 'Submitting…' : 'Submit Upgrade Request' }}
            </button>
          </div>
        </form>
      </section>
    </div>
  `,
  styles: `
    .kyc-wrap {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .header-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
      padding: 1.4rem 1.5rem;
    }
    .header-bar h2 {
      margin: 0.45rem 0 0.25rem;
      font-size: 1.4rem;
    }
    .status-cluster {
      display: flex;
      gap: 0.45rem;
      flex-wrap: wrap;
    }
    .subtitle {
      margin: 0;
      font-size: 0.86rem;
      max-width: 60ch;
    }
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 0.9rem;
    }
    .card h3 {
      margin: 0;
      font-size: 1.1rem;
    }
    .profile-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
      gap: 0.8rem;
      font-size: 0.8rem;
    }
    .profile-grid div {
      display: flex;
      flex-direction: column;
      gap: 0.18rem;
    }
    .small {
      font-size: 0.72rem;
    }
    .alert-box {
      padding: 0.75rem 0.9rem;
      border-radius: var(--radius-sm);
      border: 1px solid var(--glass-border);
    }
    .alert-box p {
      margin: 0.25rem 0 0;
      font-size: 0.84rem;
    }
    .alert-box.error {
      background: var(--status-error-bg);
      border-color: var(--status-error-border);
      color: var(--status-error-fg);
    }
    .alert-box.warn {
      background: var(--status-warn-bg);
      border-color: var(--status-warn-border);
      color: var(--status-warn-fg);
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.8rem;
    }
    th,
    td {
      text-align: left;
      padding: 0.65rem 0.72rem;
      border-bottom: 1px solid var(--glass-border);
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .num {
      text-align: right;
      white-space: nowrap;
    }
    .sans {
      font-family: var(--font-sans);
    }
    .current-row {
      background: var(--accent-soft);
    }
    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
      gap: 0.85rem;
    }
    .form-actions {
      margin-top: 0.9rem;
    }
  `,
})
export class KycPageComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly http = inject(HttpClient);
  private readonly authService = inject(AuthService);
  private readonly toast = inject(ToastService);

  readonly tierMatrix = KYC_TIER_MATRIX;
  readonly profile = signal<KycProfile | null>(null);
  readonly submitting = signal(false);
  readonly conflictError = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    documentType: ['PASSPORT' as KycDocumentType, [Validators.required]],
    documentLast4: ['', [Validators.required, Validators.pattern(LAST4_PATTERN)]],
  });

  ngOnInit(): void {
    this.authService.loadMyKyc().subscribe({
      next: (res) => this.profile.set(res),
      error: () => {},
    });
  }

  submit(): void {
    this.conflictError.set(null);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const { documentType, documentLast4 } = this.form.getRawValue();
    this.submitting.set(true);
    this.http
      .post<KycProfile>(`${API_CONFIG.baseUrl}/api/v1/kyc/submissions`, {
        documentType,
        documentNumber: documentLast4.trim().toUpperCase(),
      })
      .subscribe({
        next: (updated) => {
          this.submitting.set(false);
          this.profile.set(updated);
          this.form.controls.documentLast4.reset('');
          this.toast.show('success', 'KYC Submitted', 'Your submission is now PENDING Admin review.');
        },
        error: (err: unknown) => {
          this.submitting.set(false);
          if (err instanceof HttpErrorResponse && err.status === 409) {
            this.conflictError.set(
              err.error?.detail || 'A pending KYC submission already exists for this account.'
            );
          }
        },
      });
  }
}
