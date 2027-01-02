import { Component, Input, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { AccountStatus, AccountSummary, PagedResponse } from '../wallet/models/wallet.models';
import { AdminService } from './services/admin.service';

@Component({
  selector: 'pf-account-controls',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">ACCOUNT GOVERNANCE</span>
          <h3>Account Search &amp; Freeze / Unfreeze</h3>
          <p class="muted subtitle">
            Search wallets (<code class="mono">GET /api/v1/admin/accounts</code>) by account number or owner/account UUID. Only <code class="mono">ROLE_ADMIN</code> may mutate status.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <form class="lookup-row" (ngSubmit)="load(0)">
        <div class="field grow">
          <label for="acct-search-query">Account Number or UUID</label>
          <input
            id="acct-search-query"
            name="query"
            type="text"
            class="mono"
            [(ngModel)]="searchQuery"
            placeholder="PFW-P-... or UUID"
          />
        </div>
        <div class="field">
          <label for="acct-status-filter">Status</label>
          <select id="acct-status-filter" name="status" [(ngModel)]="statusFilter">
            <option value="">All Statuses</option>
            <option value="ACTIVE">ACTIVE</option>
            <option value="FROZEN">FROZEN</option>
            <option value="CLOSED">CLOSED</option>
          </select>
        </div>
        <div class="field">
          <label for="acct-type-filter">Type</label>
          <select id="acct-type-filter" name="accountType" [(ngModel)]="typeFilter">
            <option value="">All Types</option>
            <option value="PERSONAL">PERSONAL</option>
            <option value="MERCHANT">MERCHANT</option>
            <option value="SYSTEM_CLEARING">SYSTEM_CLEARING</option>
            <option value="SYSTEM_FEE_REVENUE">SYSTEM_FEE_REVENUE</option>
            <option value="SYSTEM_SETTLEMENT">SYSTEM_SETTLEMENT</option>
          </select>
        </div>
        <button type="submit" class="btn btn-primary lookup-btn" [disabled]="loading()">
          {{ loading() ? 'Searching…' : 'Search' }}
        </button>
      </form>

      @if (loading() && accounts().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading accounts" />
      } @else if (accounts().length > 0) {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Account Number</th>
                <th>Type</th>
                <th class="num">Balance</th>
                <th>Status</th>
                <th>Owner</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (item of accounts(); track item.id) {
                <tr
                  class="clickable-row"
                  [class.selected-row]="account()?.id === item.id"
                  (click)="selectAccount(item)"
                >
                  <td><strong>{{ item.accountNumber }}</strong></td>
                  <td>{{ item.accountType }}</td>
                  <td class="num">{{ item.currency }} {{ item.balance }}</td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-success]="item.status === 'ACTIVE'"
                      [class.pill-warn]="item.status === 'FROZEN'"
                      [class.pill-error]="item.status === 'CLOSED'"
                    >
                      {{ item.status }}
                    </span>
                  </td>
                  <td class="break">{{ item.ownerUserId || 'SYSTEM' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>

        @if (pageMeta(); as p) {
          <div class="pager mono">
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} accounts</span>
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
      } @else {
        <p class="muted empty">No accounts match the current search filter.</p>
      }

      @if (account(); as acct) {
        <div class="acct-panel glass-panel">
          <div class="acct-top">
            <div>
              <strong class="mono acct-num">{{ acct.accountNumber }}</strong>
              <span class="mono subtle small"> · {{ acct.accountType }}</span>
            </div>
            <span
              class="pill mono"
              [class.pill-success]="acct.status === 'ACTIVE'"
              [class.pill-warn]="acct.status === 'FROZEN'"
              [class.pill-error]="acct.status === 'CLOSED'"
            >
              {{ acct.status }}
            </span>
          </div>

          <div class="acct-grid mono">
            <div><span class="subtle small">Account ID</span><strong class="break">{{ acct.id }}</strong></div>
            <div><span class="subtle small">Owner User ID</span><strong class="break">{{ acct.ownerUserId || 'SYSTEM' }}</strong></div>
            <div><span class="subtle small">Balance</span><strong>{{ acct.currency }} {{ acct.balance }}</strong></div>
            <div><span class="subtle small">Version</span><strong>v{{ acct.version }}</strong></div>
          </div>

          @if (isAdmin) {
            <div class="status-controls">
              <div class="field grow">
                <label for="acct-reason">Status Change Reason (optional, max 500 chars)</label>
                <input
                  id="acct-reason"
                  type="text"
                  maxlength="500"
                  [(ngModel)]="statusReason"
                  placeholder="Temporary compliance review"
                />
              </div>
              <div class="action-btns">
                <button
                  type="button"
                  class="btn btn-ghost"
                  [disabled]="updating() || acct.status === 'ACTIVE' || acct.status === 'CLOSED'"
                  (click)="requestStatusChange('ACTIVE')"
                >
                  Unfreeze (ACTIVE)
                </button>
                <button
                  type="button"
                  class="btn btn-primary"
                  [disabled]="updating() || acct.status === 'FROZEN' || acct.status === 'CLOSED'"
                  (click)="requestStatusChange('FROZEN')"
                >
                  Freeze (FROZEN)
                </button>
                <button
                  type="button"
                  class="btn btn-danger"
                  [disabled]="updating() || acct.status === 'CLOSED'"
                  (click)="requestStatusChange('CLOSED')"
                >
                  Close (CLOSED)
                </button>
              </div>
            </div>
          } @else {
            <p class="readonly-note mono">Read-only Auditor mode: status mutation controls are hidden.</p>
          }
        </div>
      }
    </section>

    @if (confirmingStatus(); as targetStatus) {
      <div class="modal-backdrop" (click)="cancelConfirm()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Confirm Account Status Change"
          (click)="$event.stopPropagation()"
        >
          <span
            class="pill mono"
            [class.pill-success]="targetStatus === 'ACTIVE'"
            [class.pill-warn]="targetStatus === 'FROZEN'"
            [class.pill-error]="targetStatus === 'CLOSED'"
          >
            CONFIRM {{ targetStatus }}
          </span>
          <h3>Transition account to {{ targetStatus }}?</h3>
          <p class="muted small mono break">{{ account()?.accountNumber }} ({{ account()?.id }})</p>
          @if (targetStatus === 'CLOSED') {
            <p class="warn-note">
              <strong>Permanent action:</strong> CLOSED cannot be reversed and requires a zero balance on non-system accounts.
            </p>
          }
          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="cancelConfirm()">Cancel</button>
            <button
              type="button"
              class="btn"
              [class.btn-primary]="targetStatus !== 'CLOSED'"
              [class.btn-danger]="targetStatus === 'CLOSED'"
              [disabled]="updating()"
              (click)="confirmChange()"
            >
              {{ updating() ? 'Updating…' : 'Confirm Status Change' }}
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
      max-width: 62ch;
    }
    .lookup-row {
      display: grid;
      grid-template-columns: minmax(200px, 1.4fr) repeat(2, minmax(140px, 0.8fr)) auto;
      gap: 0.65rem;
      align-items: end;
    }
    .lookup-btn {
      white-space: nowrap;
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
      padding: 0.58rem 0.65rem;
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
    .clickable-row {
      cursor: pointer;
    }
    .clickable-row:hover,
    .selected-row {
      background: var(--bg-hover);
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
      padding: 0.28rem 0.56rem;
      font-size: 0.7rem;
    }
    .acct-panel {
      padding: 1.1rem 1.2rem;
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }
    .acct-top {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 0.5rem;
    }
    .acct-num {
      font-size: 1.05rem;
    }
    .acct-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
      gap: 0.75rem;
      font-size: 0.78rem;
    }
    .acct-grid div {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
    }
    .small {
      font-size: 0.72rem;
    }
    .break {
      word-break: break-all;
    }
    .status-controls {
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
      padding-top: 0.85rem;
      border-top: 1px solid var(--glass-border);
    }
    .action-btns {
      display: flex;
      flex-wrap: wrap;
      gap: 0.6rem;
    }
    .readonly-note {
      margin: 0;
      padding-top: 0.7rem;
      border-top: 1px solid var(--glass-border);
      font-size: 0.76rem;
      color: var(--status-warn-fg);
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
    @media (max-width: 820px) {
      .lookup-row {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class AccountControlsComponent implements OnInit {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  searchQuery = '';
  statusFilter: AccountStatus | '' = '';
  typeFilter = '';
  statusReason = '';

  readonly loading = signal(false);
  readonly updating = signal(false);
  readonly accounts = signal<AccountSummary[]>([]);
  readonly pageMeta = signal<PagedResponse<AccountSummary> | null>(null);
  readonly account = signal<AccountSummary | null>(null);
  readonly confirmingStatus = signal<AccountStatus | null>(null);

  ngOnInit(): void {
    this.load(0);
  }

  load(page: number): void {
    this.loading.set(true);
    this.adminService
      .listAccounts({
        query: this.searchQuery,
        status: this.statusFilter,
        accountType: this.typeFilter,
        page,
        size: 10,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.accounts.set(res.content);
          this.pageMeta.set(res);
        },
        error: () => this.loading.set(false),
      });
  }

  selectAccount(acct: AccountSummary): void {
    this.account.set(acct);
  }

  requestStatusChange(status: AccountStatus): void {
    if (!this.isAdmin || !this.account()) {
      return;
    }
    this.confirmingStatus.set(status);
  }

  cancelConfirm(): void {
    this.confirmingStatus.set(null);
  }

  confirmChange(): void {
    const acct = this.account();
    const status = this.confirmingStatus();
    if (!this.isAdmin || !acct || !status) {
      return;
    }
    this.updating.set(true);
    const reason = this.statusReason.trim();
    this.adminService
      .updateAccountStatus(acct.id, {
        status,
        ...(reason ? { reason } : {}),
      })
      .subscribe({
        next: (updated) => {
          this.updating.set(false);
          this.account.set(updated);
          this.accounts.update((list) => list.map((a) => (a.id === updated.id ? updated : a)));
          this.statusReason = '';
          this.confirmingStatus.set(null);
          this.toast.show('success', 'Account Updated', `${updated.accountNumber} is now ${updated.status}.`);
        },
        error: () => this.updating.set(false),
      });
  }
}
