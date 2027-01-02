import { Component, Input, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { AccountStatus, AccountSummary } from '../wallet/models/wallet.models';
import { AdminService } from './services/admin.service';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

@Component({
  selector: 'pf-account-controls',
  standalone: true,
  imports: [FormsModule],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">ACCOUNT GOVERNANCE</span>
          <h3>Account Lookup &amp; Freeze / Unfreeze</h3>
          <p class="muted subtitle">
            Inspect any wallet via <code class="mono">GET /api/v1/accounts/&#123;id&#125;</code>. Only <code class="mono">ROLE_ADMIN</code> may transition status to <code class="mono">ACTIVE</code>, <code class="mono">FROZEN</code>, or <code class="mono">CLOSED</code>.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <form class="lookup-row" (ngSubmit)="lookup()">
        <div class="field grow">
          <label for="acct-lookup-id">Wallet Account UUID</label>
          <input
            id="acct-lookup-id"
            name="accountId"
            type="text"
            class="mono"
            [(ngModel)]="accountIdInput"
            placeholder="00000000-0000-0000-0000-000000000000"
          />
        </div>
        <button type="submit" class="btn btn-primary lookup-btn" [disabled]="loading()">
          {{ loading() ? 'Looking up…' : 'Inspect Account' }}
        </button>
      </form>
      @if (inputError()) {
        <span class="field-error">{{ inputError() }}</span>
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
      } @else {
        <p class="muted empty">Enter a wallet account UUID to inspect its balance, owner, and operational status.</p>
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
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.65rem;
    }
    .grow {
      flex: 1;
      min-width: 240px;
    }
    .lookup-btn {
      white-space: nowrap;
      height: 41px;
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
  `,
})
export class AccountControlsComponent {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  accountIdInput = '';
  statusReason = '';

  readonly loading = signal(false);
  readonly updating = signal(false);
  readonly inputError = signal<string | null>(null);
  readonly account = signal<AccountSummary | null>(null);
  readonly confirmingStatus = signal<AccountStatus | null>(null);

  lookup(): void {
    this.inputError.set(null);
    const id = this.accountIdInput.trim();
    if (!UUID_PATTERN.test(id)) {
      this.inputError.set('Enter a valid wallet account UUID.');
      return;
    }
    this.loading.set(true);
    this.adminService.getAccount(id).subscribe({
      next: (acct) => {
        this.loading.set(false);
        this.account.set(acct);
      },
      error: () => {
        this.loading.set(false);
        this.account.set(null);
      },
    });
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
          this.statusReason = '';
          this.confirmingStatus.set(null);
          this.toast.show('success', 'Account Updated', `${updated.accountNumber} is now ${updated.status}.`);
        },
        error: () => this.updating.set(false),
      });
  }
}
