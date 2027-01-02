import { Component, Input, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { PagedResponse } from '../wallet/models/wallet.models';
import { AdminKycProfileResponse, KycStatus, KycTier } from './models/admin.models';
import { AdminService } from './services/admin.service';

@Component({
  selector: 'pf-kyc-queue',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">COMPLIANCE REVIEW</span>
          <h3>KYC Approval &amp; Rejection Queue</h3>
          <p class="muted subtitle">
            Live paginated queue (<code class="mono">GET /api/v1/admin/kyc</code>). Only masked <code class="mono">documentType</code> + <code class="mono">last4</code> are ever exposed.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <form class="filter-row" (ngSubmit)="load(0)">
        <div class="field">
          <label for="kyc-status-filter">Status</label>
          <select id="kyc-status-filter" name="status" [(ngModel)]="statusFilter" (ngModelChange)="load(0)">
            <option value="PENDING">PENDING</option>
            <option value="APPROVED">APPROVED</option>
            <option value="REJECTED">REJECTED</option>
            <option value="">All Statuses</option>
          </select>
        </div>
        <button type="submit" class="btn btn-ghost refresh-btn" [disabled]="loading()">
          {{ loading() ? 'Loading…' : '↻ Refresh' }}
        </button>
      </form>

      @if (loading() && items().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading KYC queue" />
      } @else if (items().length === 0) {
        <p class="muted empty">No KYC profiles match the selected status.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>KYC Profile ID</th>
                <th>User ID</th>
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
                  <td class="break">{{ item.userId }}</td>
                  <td class="nowrap">{{ item.documentType }} ••••{{ item.documentLast4 }}</td>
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
                  <td>
                    @if (isAdmin && item.status === 'PENDING') {
                      <select
                        class="tier-select mono"
                        [ngModel]="selectedTierFor(item.id)"
                        (ngModelChange)="setTierFor(item.id, $event)"
                        [attr.aria-label]="'Approval tier for ' + item.id"
                      >
                        <option value="TIER_1">TIER_1</option>
                        <option value="TIER_2">TIER_2</option>
                      </select>
                    } @else {
                      {{ item.tier }}
                    }
                  </td>
                  <td class="reason-cell">{{ item.rejectionReason || '—' }}</td>
                  @if (isAdmin) {
                    <td>
                      @if (item.status === 'PENDING') {
                        <div class="actions">
                          <button
                            type="button"
                            class="btn btn-primary xs-btn"
                            [disabled]="busyId() === item.id"
                            (click)="approve(item.id)"
                          >
                            Approve ({{ selectedTierFor(item.id) }})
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

        @if (pageMeta(); as p) {
          <div class="pager mono">
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} profiles</span>
            <div class="pager-btns">
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasPrevious || loading()" (click)="load(p.page - 1)">
                ← Prev
              </button>
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasNext || loading()" (click)="load(p.page + 1)">
                Next →
              </button>
            </div>
          </div>
        }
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
    .filter-row {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.65rem;
    }
    .refresh-btn {
      height: 41px;
    }
    .tier-select {
      padding: 0.26rem 0.45rem;
      border-radius: 6px;
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      font-size: 0.72rem;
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
      padding: 0.62rem 0.65rem;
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
    .nowrap {
      white-space: nowrap;
    }
    .reason-cell {
      font-family: var(--font-sans);
      min-width: 140px;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.38rem;
    }
    .xs-btn {
      padding: 0.3rem 0.6rem;
      font-size: 0.7rem;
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
export class KycQueueComponent implements OnInit {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  statusFilter: KycStatus | '' = 'PENDING';

  readonly loading = signal(false);
  readonly items = signal<AdminKycProfileResponse[]>([]);
  readonly pageMeta = signal<PagedResponse<AdminKycProfileResponse> | null>(null);
  readonly busyId = signal<string | null>(null);
  readonly rejectingId = signal<string | null>(null);
  readonly rejectReason = signal('');
  private readonly tierSelections = signal<Record<string, KycTier>>({});

  ngOnInit(): void {
    this.load(0);
  }

  load(page: number): void {
    this.loading.set(true);
    this.adminService.listKycProfiles({ status: this.statusFilter, page, size: 20 }).subscribe({
      next: (res) => {
        this.loading.set(false);
        this.items.set(res.content);
        this.pageMeta.set(res);
      },
      error: () => this.loading.set(false),
    });
  }

  selectedTierFor(id: string): KycTier {
    return this.tierSelections()[id] ?? 'TIER_1';
  }

  setTierFor(id: string, tier: KycTier): void {
    this.tierSelections.update((map) => ({ ...map, [id]: tier }));
  }

  approve(id: string): void {
    if (!this.isAdmin) {
      return;
    }
    const tier = this.selectedTierFor(id);
    this.busyId.set(id);
    this.adminService.decideKyc(id, { decision: 'APPROVED', tier }).subscribe({
      next: (res) => {
        this.busyId.set(null);
        this.items.update((list) => list.map((item) => (item.id === id ? res : item)));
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
          this.items.update((list) => list.map((item) => (item.id === id ? res : item)));
          this.closeRejectModal();
          this.toast.show('info', 'KYC Rejected', 'Rejection reason recorded.');
        },
        error: () => this.busyId.set(null),
      });
  }
}
