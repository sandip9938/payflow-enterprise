import { Component, Input, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SettlementResponse, SettlementStatus } from './models/admin.models';
import { AdminService } from './services/admin.service';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

@Component({
  selector: 'pf-settlement-queue',
  standalone: true,
  imports: [FormsModule],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">MERCHANT PAYOUTS</span>
          <h3>Settlement Decision Queue</h3>
          <p class="muted subtitle">
            Approve, mark <code class="mono">PAID</code>, or <code class="mono">REJECTED</code> via <code class="mono">PATCH /api/v1/admin/settlements/&#123;id&#125;/decision</code>.
            Rejecting posts a compensating <code class="mono">REVERSAL</code> journal back to the merchant wallet.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <p class="info-note">
        No bulk <code class="mono">GET /api/v1/admin/settlements</code> queue endpoint is exposed yet by <code class="mono">merchant-service</code>; enter a settlement payout UUID below to execute an Admin decision.
      </p>

      @if (isAdmin) {
        <div class="decision-form">
          <div class="field grow">
            <label for="stl-id-input">Settlement Payout UUID</label>
            <input
              id="stl-id-input"
              type="text"
              class="mono"
              [(ngModel)]="settlementId"
              placeholder="00000000-0000-0000-0000-000000000000"
            />
          </div>
          <div class="field">
            <label for="stl-bank-ref">Bank Reference (optional for PAID, max 128)</label>
            <input
              id="stl-bank-ref"
              type="text"
              class="mono"
              maxlength="128"
              [(ngModel)]="bankReference"
              placeholder="HDFC-00012345"
            />
          </div>
        </div>

        @if (errorMsg()) {
          <span class="field-error">{{ errorMsg() }}</span>
        }

        <div class="btn-row">
          <button
            type="button"
            class="btn btn-primary"
            [disabled]="submitting()"
            (click)="decide('APPROVED')"
          >
            Approve
          </button>
          <button
            type="button"
            class="btn btn-ghost"
            [disabled]="submitting()"
            (click)="decide('PAID')"
          >
            Mark PAID
          </button>
          <button
            type="button"
            class="btn btn-danger"
            [disabled]="submitting()"
            (click)="openRejectConfirm()"
          >
            Reject &amp; Reverse to Wallet
          </button>
        </div>
      }

      @if (history().length === 0) {
        <p class="muted empty">
          {{ isAdmin ? 'No settlement decisions executed in this session yet.' : 'Read-only Auditor mode: settlement decision controls are disabled.' }}
        </p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Settlement ID</th>
                <th>Merchant ID</th>
                <th class="num">Amount</th>
                <th>Status</th>
                <th>Bank Ref</th>
                <th>Journal ID</th>
                <th>Updated</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (row of history(); track row.id + row.updatedAt) {
                <tr>
                  <td class="break">{{ row.id }}</td>
                  <td class="break">{{ row.merchantId }}</td>
                  <td class="num">{{ row.currency }} {{ row.amount }}</td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-success]="row.status === 'PAID' || row.status === 'APPROVED'"
                      [class.pill-error]="row.status === 'REJECTED'"
                      [class.pill-warn]="row.status === 'REQUESTED'"
                    >
                      {{ row.status }}
                    </span>
                  </td>
                  <td>{{ row.bankReference || '—' }}</td>
                  <td class="break">{{ row.journalId || '—' }}</td>
                  <td class="nowrap">{{ row.updatedAt }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </section>

    @if (confirmingRejectId(); as targetId) {
      <div class="modal-backdrop" (click)="closeRejectConfirm()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Confirm Settlement Rejection and Reversal"
          (click)="$event.stopPropagation()"
        >
          <span class="pill pill-error mono">IRREVERSIBLE REVERSAL</span>
          <h3>Reject settlement &amp; reverse funds?</h3>
          <p class="muted small mono break">Settlement ID: {{ targetId }}</p>
          <p class="warn-note">
            <strong>Warning:</strong> Rejecting this settlement posts a compensating <code class="mono">REVERSAL</code> journal back to the merchant wallet.
          </p>
          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="closeRejectConfirm()">Cancel</button>
            <button
              type="button"
              class="btn btn-danger"
              [disabled]="submitting()"
              (click)="confirmReject()"
            >
              {{ submitting() ? 'Reversing…' : 'Confirm Reject & Reverse' }}
            </button>
          </div>
        </div>
      </div>
    }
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
      max-width: 64ch;
    }
    .info-note {
      margin: 0;
      padding: 0.65rem 0.85rem;
      border-radius: var(--radius-sm);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      font-size: 0.8rem;
      color: var(--text-secondary);
    }
    .decision-form {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
      gap: 0.8rem;
    }
    .btn-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.65rem;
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
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
    .small {
      font-size: 0.74rem;
    }
    .warn-note {
      margin: 0;
      padding: 0.65rem 0.8rem;
      border-radius: var(--radius-sm);
      background: var(--status-error-bg);
      border: 1px solid var(--status-error-border);
      color: var(--status-error-fg);
      font-size: 0.8rem;
    }
    .modal-backdrop {
      position: fixed;
      inset: 0;
      z-index: 1040;
      display: flex;
      justify-content: center;
      align-items: center;
      padding: 1rem;
      background: rgba(5, 8, 16, 0.64);
      backdrop-filter: blur(6px);
    }
    .modal {
      width: min(460px, 100%);
      padding: 1.4rem;
      display: flex;
      flex-direction: column;
      gap: 0.85rem;
      background: var(--bg-surface-strong);
      border-color: var(--glass-border-strong);
    }
    .modal h3 {
      margin: 0;
    }
    .modal-actions {
      display: flex;
      justify-content: flex-end;
      gap: 0.6rem;
    }
  `,
})
export class SettlementQueueComponent {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  settlementId = '';
  bankReference = '';

  readonly submitting = signal(false);
  readonly errorMsg = signal<string | null>(null);
  readonly history = signal<SettlementResponse[]>([]);
  readonly confirmingRejectId = signal<string | null>(null);

  openRejectConfirm(): void {
    if (!this.isAdmin) {
      return;
    }
    this.errorMsg.set(null);
    const id = this.settlementId.trim();
    if (!UUID_PATTERN.test(id)) {
      this.errorMsg.set('Enter a valid settlement payout UUID.');
      return;
    }
    this.confirmingRejectId.set(id);
  }

  closeRejectConfirm(): void {
    this.confirmingRejectId.set(null);
  }

  confirmReject(): void {
    if (!this.isAdmin || !this.confirmingRejectId()) {
      return;
    }
    this.decide('REJECTED');
  }

  decide(decision: Exclude<SettlementStatus, 'REQUESTED'>): void {
    if (!this.isAdmin) {
      return;
    }
    this.errorMsg.set(null);
    const id = decision === 'REJECTED' && this.confirmingRejectId()
      ? this.confirmingRejectId()!
      : this.settlementId.trim();
    if (!UUID_PATTERN.test(id)) {
      this.errorMsg.set('Enter a valid settlement payout UUID.');
      return;
    }

    this.submitting.set(true);
    const ref = this.bankReference.trim();
    this.adminService
      .decideSettlement(id, {
        decision,
        ...(ref ? { bankReference: ref } : {}),
      })
      .subscribe({
        next: (res) => {
          this.submitting.set(false);
          if (decision === 'REJECTED') {
            this.confirmingRejectId.set(null);
          }
          this.history.update((list) => [res, ...list.filter((r) => r.id !== res.id)]);
          this.toast.show(
            decision === 'REJECTED' ? 'info' : 'success',
            `Settlement ${res.status}`,
            decision === 'REJECTED'
              ? 'Compensating reversal journal posted to merchant wallet.'
              : `Settlement ${res.id.slice(0, 8)}… updated to ${res.status}.`
          );
        },
        error: () => this.submitting.set(false),
      });
  }
}
