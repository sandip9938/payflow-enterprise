import { Component, Input, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { PagedResponse } from '../wallet/models/wallet.models';
import { SettlementResponse, SettlementStatus } from './models/admin.models';
import { AdminService } from './services/admin.service';

@Component({
  selector: 'pf-settlement-queue',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">MERCHANT PAYOUTS</span>
          <h3>Settlement Decision Queue</h3>
          <p class="muted subtitle">
            Live paginated payouts (<code class="mono">GET /api/v1/admin/settlements</code>). Rejecting posts a compensating <code class="mono">REVERSAL</code> journal back to the merchant wallet.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <form class="filter-row" (ngSubmit)="load(0)">
        <div class="field">
          <label for="stl-status-filter">Status</label>
          <select id="stl-status-filter" name="status" [(ngModel)]="statusFilter" (ngModelChange)="load(0)">
            <option value="REQUESTED">REQUESTED</option>
            <option value="APPROVED">APPROVED</option>
            <option value="PAID">PAID</option>
            <option value="REJECTED">REJECTED</option>
            <option value="">All Statuses</option>
          </select>
        </div>
        <div class="field grow">
          <label for="stl-bank-ref">Bank Reference (optional when marking PAID)</label>
          <input
            id="stl-bank-ref"
            type="text"
            class="mono"
            name="bankRef"
            maxlength="128"
            [(ngModel)]="bankReference"
            placeholder="HDFC-00012345"
          />
        </div>
        <button type="submit" class="btn btn-ghost refresh-btn" [disabled]="loading()">
          {{ loading() ? 'Loading…' : '↻ Refresh' }}
        </button>
      </form>

      @if (loading() && items().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading settlement queue" />
      } @else if (items().length === 0) {
        <p class="muted empty">No settlement payouts match the selected status.</p>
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
                @if (isAdmin) {
                  <th>Decision</th>
                }
              </tr>
            </thead>
            <tbody class="mono">
              @for (row of items(); track row.id) {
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
                  @if (isAdmin) {
                    <td>
                      @if (row.status === 'REQUESTED' || row.status === 'APPROVED') {
                        <div class="actions">
                          @if (row.status === 'REQUESTED') {
                            <button
                              type="button"
                              class="btn btn-primary xs-btn"
                              [disabled]="submittingId() === row.id"
                              (click)="decide(row.id, 'APPROVED')"
                            >
                              Approve
                            </button>
                          }
                          <button
                            type="button"
                            class="btn btn-ghost xs-btn"
                            [disabled]="submittingId() === row.id"
                            (click)="decide(row.id, 'PAID')"
                          >
                            Mark PAID
                          </button>
                          <button
                            type="button"
                            class="btn btn-danger xs-btn"
                            [disabled]="submittingId() === row.id"
                            (click)="openRejectConfirm(row.id)"
                          >
                            Reject
                          </button>
                        </div>
                      } @else {
                        <span class="subtle small">Final</span>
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
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} payouts</span>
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
              [disabled]="submittingId() === targetId"
              (click)="confirmReject()"
            >
              {{ submittingId() === targetId ? 'Reversing…' : 'Confirm Reject & Reverse' }}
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
    .filter-row {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.65rem;
    }
    .grow {
      flex: 1;
      min-width: 200px;
    }
    .refresh-btn {
      height: 41px;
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
    .num {
      text-align: right;
      white-space: nowrap;
    }
    .break {
      word-break: break-all;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.35rem;
    }
    .xs-btn {
      padding: 0.28rem 0.56rem;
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
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
    .small {
      font-size: 0.72rem;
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
export class SettlementQueueComponent implements OnInit {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  statusFilter: SettlementStatus | '' = 'REQUESTED';
  bankReference = '';

  readonly loading = signal(false);
  readonly submittingId = signal<string | null>(null);
  readonly items = signal<SettlementResponse[]>([]);
  readonly pageMeta = signal<PagedResponse<SettlementResponse> | null>(null);
  readonly confirmingRejectId = signal<string | null>(null);

  ngOnInit(): void {
    this.load(0);
  }

  load(page: number): void {
    this.loading.set(true);
    this.adminService.listSettlements({ status: this.statusFilter, page, size: 20 }).subscribe({
      next: (res) => {
        this.loading.set(false);
        this.items.set(res.content);
        this.pageMeta.set(res);
      },
      error: () => this.loading.set(false),
    });
  }

  openRejectConfirm(id: string): void {
    if (!this.isAdmin) {
      return;
    }
    this.confirmingRejectId.set(id);
  }

  closeRejectConfirm(): void {
    this.confirmingRejectId.set(null);
  }

  confirmReject(): void {
    const id = this.confirmingRejectId();
    if (!this.isAdmin || !id) {
      return;
    }
    this.decide(id, 'REJECTED');
  }

  decide(id: string, decision: Exclude<SettlementStatus, 'REQUESTED'>): void {
    if (!this.isAdmin) {
      return;
    }
    this.submittingId.set(id);
    const ref = this.bankReference.trim();
    this.adminService
      .decideSettlement(id, {
        decision,
        ...(ref ? { bankReference: ref } : {}),
      })
      .subscribe({
        next: (res) => {
          this.submittingId.set(null);
          if (decision === 'REJECTED') {
            this.confirmingRejectId.set(null);
          }
          this.items.update((list) => list.map((r) => (r.id === res.id ? res : r)));
          this.toast.show(
            decision === 'REJECTED' ? 'info' : 'success',
            `Settlement ${res.status}`,
            decision === 'REJECTED'
              ? 'Compensating reversal journal posted to merchant wallet.'
              : `Settlement ${res.id.slice(0, 8)}… updated to ${res.status}.`
          );
        },
        error: () => this.submittingId.set(null),
      });
  }
}
