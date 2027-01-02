import { Component, Input, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { KycQueueItem, KycTier } from './models/admin.models';
import { AdminService } from './services/admin.service';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

@Component({
  selector: 'pf-kyc-queue',
  standalone: true,
  imports: [FormsModule],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">COMPLIANCE REVIEW</span>
          <h3>KYC Approval &amp; Rejection Queue</h3>
          <p class="muted subtitle">
            Executes <code class="mono">PATCH /api/v1/admin/kyc/&#123;id&#125;/decision</code>. Only masked <code class="mono">documentType</code> + <code class="mono">last4</code> are ever returned or rendered.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <p class="info-note">
        No bulk <code class="mono">GET /api/v1/admin/kyc</code> queue endpoint is exposed yet by <code class="mono">identity-kyc-service</code>; enter a pending KYC profile UUID below to review and record a decision.
      </p>

      @if (isAdmin) {
        <form class="add-row" (ngSubmit)="addSubmission()">
          <div class="field grow">
            <label for="kyc-id-input">Pending KYC Profile UUID</label>
            <input
              id="kyc-id-input"
              type="text"
              class="mono"
              name="profileId"
              [(ngModel)]="newProfileId"
              placeholder="00000000-0000-0000-0000-000000000000"
            />
          </div>
          <div class="field">
            <label for="kyc-tier-select">Approve Tier</label>
            <select id="kyc-tier-select" name="approveTier" [(ngModel)]="selectedTier">
              <option value="TIER_1">TIER_1</option>
              <option value="TIER_2">TIER_2</option>
            </select>
          </div>
          <button type="submit" class="btn btn-primary add-btn">Add to Queue</button>
        </form>
        @if (inputError()) {
          <span class="field-error">{{ inputError() }}</span>
        }
      }

      @if (items().length === 0) {
        <p class="muted empty">
          {{ isAdmin ? 'No KYC submissions queued in this session yet.' : 'Read-only Auditor mode: no KYC mutation actions are enabled.' }}
        </p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>KYC Profile ID</th>
                <th>Document</th>
                <th>Status</th>
                <th>Tier</th>
                <th>Rejection Reason</th>
                @if (isAdmin) {
                  <th>Actions</th>
                }
              </tr>
            </thead>
            <tbody class="mono">
              @for (item of items(); track item.id) {
                <tr>
                  <td class="break">{{ item.id }}</td>
                  <td>
                    @if (item.documentType) {
                      {{ item.documentType }} ••••{{ item.documentLast4 }}
                    } @else {
                      <span class="subtle">Masked on decision</span>
                    }
                  </td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-warn]="item.status === 'PENDING'"
                      [class.pill-success]="item.status === 'APPROVED'"
                      [class.pill-error]="item.status === 'REJECTED'"
                    >
                      {{ item.status }}
                    </span>
                  </td>
                  <td>{{ item.tier || '—' }}</td>
                  <td class="reason-cell">{{ item.rejectionReason || '—' }}</td>
                  @if (isAdmin) {
                    <td>
                      @if (item.status === 'PENDING') {
                        <div class="actions">
                          <button
                            type="button"
                            class="btn btn-primary xs-btn"
                            [disabled]="busyId() === item.id"
                            (click)="approve(item.id, item.tier || 'TIER_1')"
                          >
                            Approve ({{ item.tier || 'TIER_1' }})
                          </button>
                          <button
                            type="button"
                            class="btn btn-danger xs-btn"
                            [disabled]="busyId() === item.id"
                            (click)="openRejectModal(item.id)"
                          >
                            Reject
                          </button>
                        </div>
                      } @else {
                        <span class="subtle small">Decided</span>
                      }
                    </td>
                  }
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </section>

    @if (rejectingId(); as targetId) {
      <div class="modal-backdrop" (click)="closeRejectModal()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Reject KYC Submission"
          (click)="$event.stopPropagation()"
        >
          <span class="pill pill-error mono">KYC REJECTION</span>
          <h3>Provide Mandatory Rejection Reason</h3>
          <p class="muted small mono break">Profile ID: {{ targetId }}</p>

          <div class="field">
            <label for="kyc-reject-reason">Rejection Reason (required, max 500 chars)</label>
            <textarea
              id="kyc-reject-reason"
              rows="4"
              maxlength="500"
              [ngModel]="rejectReason()"
              (ngModelChange)="rejectReason.set($event)"
              placeholder="Explain why the KYC submission could not be approved..."
            ></textarea>
            @if (!rejectReason().trim()) {
              <span class="field-error">A non-empty rejection reason is required.</span>
            }
          </div>

          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="closeRejectModal()">Cancel</button>
            <button
              type="button"
              class="btn btn-danger"
              [disabled]="!rejectReason().trim() || busyId() === targetId"
              (click)="confirmReject()"
            >
              {{ busyId() === targetId ? 'Submitting…' : 'Confirm Reject' }}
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
    .add-row {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.65rem;
    }
    .grow {
      flex: 1;
      min-width: 240px;
    }
    .add-btn {
      white-space: nowrap;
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
      vertical-align: middle;
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .break {
      word-break: break-all;
    }
    .reason-cell {
      font-family: var(--font-sans);
      min-width: 150px;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }
    .xs-btn {
      padding: 0.3rem 0.62rem;
      font-size: 0.72rem;
    }
    .small {
      font-size: 0.74rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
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
      width: min(480px, 100%);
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
export class KycQueueComponent {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  newProfileId = '';
  selectedTier: KycTier = 'TIER_1';

  readonly inputError = signal<string | null>(null);
  readonly items = signal<KycQueueItem[]>([]);
  readonly busyId = signal<string | null>(null);
  readonly rejectingId = signal<string | null>(null);
  readonly rejectReason = signal('');

  addSubmission(): void {
    this.inputError.set(null);
    const id = this.newProfileId.trim();
    if (!UUID_PATTERN.test(id)) {
      this.inputError.set('Enter a valid KYC profile UUID.');
      return;
    }
    if (this.items().some((item) => item.id.toLowerCase() === id.toLowerCase())) {
      this.inputError.set('That KYC profile UUID is already in the queue.');
      return;
    }
    this.items.update((list) => [
      {
        id,
        status: 'PENDING',
        tier: this.selectedTier,
        documentType: null,
        documentLast4: null,
        rejectionReason: null,
        verifiedBy: null,
        verifiedAt: null,
      },
      ...list,
    ]);
    this.newProfileId = '';
  }

  approve(id: string, tier: KycTier): void {
    if (!this.isAdmin) {
      return;
    }
    this.busyId.set(id);
    this.adminService
      .decideKyc(id, { decision: 'APPROVED', tier })
      .subscribe({
        next: (res) => {
          this.busyId.set(null);
          this.items.update((list) =>
            list.map((item) =>
              item.id === id
                ? {
                    id: res.id,
                    status: res.status,
                    tier: res.tier,
                    documentType: res.documentType,
                    documentLast4: res.documentLast4,
                    rejectionReason: res.rejectionReason,
                    verifiedBy: res.verifiedBy,
                    verifiedAt: res.verifiedAt,
                  }
                : item
            )
          );
          this.toast.show('success', 'KYC Approved', `Upgraded to ${res.tier}.`);
        },
        error: () => this.busyId.set(null),
      });
  }

  openRejectModal(id: string): void {
    if (!this.isAdmin) {
      return;
    }
    this.rejectReason.set('');
    this.rejectingId.set(id);
  }

  closeRejectModal(): void {
    this.rejectingId.set(null);
    this.rejectReason.set('');
  }

  confirmReject(): void {
    const id = this.rejectingId();
    const reason = this.rejectReason().trim();
    if (!this.isAdmin || !id || !reason) {
      return;
    }
    this.busyId.set(id);
    this.adminService
      .decideKyc(id, { decision: 'REJECTED', rejectionReason: reason })
      .subscribe({
        next: (res) => {
          this.busyId.set(null);
          this.items.update((list) =>
            list.map((item) =>
              item.id === id
                ? {
                    id: res.id,
                    status: res.status,
                    tier: res.tier,
                    documentType: res.documentType,
                    documentLast4: res.documentLast4,
                    rejectionReason: res.rejectionReason,
                    verifiedBy: res.verifiedBy,
                    verifiedAt: res.verifiedAt,
                  }
                : item
            )
          );
          this.closeRejectModal();
          this.toast.show('info', 'KYC Rejected', 'Rejection reason recorded.');
        },
        error: () => this.busyId.set(null),
      });
  }
}
