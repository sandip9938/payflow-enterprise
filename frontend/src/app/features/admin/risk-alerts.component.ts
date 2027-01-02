import { Component, Input, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { PagedResponse } from '../wallet/models/wallet.models';
import { RiskAlertResponse, RiskAlertStatus, RiskSeverity } from './models/admin.models';
import { AdminService } from './services/admin.service';

@Component({
  selector: 'pf-risk-alerts',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill pill-warn mono">RISK &amp; VELOCITY GUARD</span>
          <h3>Risk Alerts Queue</h3>
          <p class="muted subtitle">
            Inspect velocity and KYC-limit risk triggers. Only <code class="mono">ROLE_ADMIN</code> may resolve alerts.
          </p>
        </div>
        @if (!isAdmin) {
          <span class="pill pill-warn mono">READ-ONLY AUDITOR</span>
        }
      </div>

      <form class="filters" (ngSubmit)="applyFilters()">
        <div class="field">
          <label for="ra-status">Status</label>
          <select id="ra-status" name="status" [(ngModel)]="statusFilter">
            <option value="">All Statuses</option>
            <option value="OPEN">OPEN</option>
            <option value="RESOLVED_SAFE">RESOLVED_SAFE</option>
            <option value="CONFIRMED_FRAUD">CONFIRMED_FRAUD</option>
          </select>
        </div>
        <div class="field">
          <label for="ra-severity">Severity</label>
          <select id="ra-severity" name="severity" [(ngModel)]="severityFilter">
            <option value="">All Severities</option>
            <option value="HIGH">HIGH</option>
            <option value="MEDIUM">MEDIUM</option>
            <option value="LOW">LOW</option>
          </select>
        </div>
        <div class="field">
          <label for="ra-rule">Rule Code</label>
          <input id="ra-rule" name="ruleCode" type="text" class="mono" [(ngModel)]="ruleCodeFilter" placeholder="VELOCITY_BURST" />
        </div>
        <div class="field">
          <label for="ra-user">User ID</label>
          <input id="ra-user" name="userId" type="text" class="mono" [(ngModel)]="userIdFilter" placeholder="UUID filter" />
        </div>
        <button type="submit" class="btn btn-primary filter-btn" [disabled]="loading()">
          {{ loading() ? 'Loading…' : 'Filter' }}
        </button>
      </form>

      @if (loading() && alerts().length === 0) {
        <pf-skeleton variant="table" [rows]="4" label="Loading risk alerts" />
      } @else if (alerts().length === 0) {
        <p class="muted empty">No risk alerts match the current filter.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Severity</th>
                <th>Rule Code</th>
                <th>Status</th>
                <th>User / Payment</th>
                <th>Details</th>
                <th>Created</th>
                @if (isAdmin) {
                  <th>Resolution</th>
                }
              </tr>
            </thead>
            <tbody class="mono">
              @for (alert of alerts(); track alert.id) {
                <tr>
                  <td>
                    <span
                      class="pill"
                      [class.pill-error]="alert.severity === 'HIGH'"
                      [class.pill-warn]="alert.severity === 'MEDIUM'"
                    >
                      {{ alert.severity }}
                    </span>
                  </td>
                  <td><strong>{{ alert.ruleCode }}</strong></td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-warn]="alert.status === 'OPEN'"
                      [class.pill-success]="alert.status === 'RESOLVED_SAFE'"
                      [class.pill-error]="alert.status === 'CONFIRMED_FRAUD'"
                    >
                      {{ alert.status }}
                    </span>
                  </td>
                  <td class="id-col">
                    <span class="break">{{ alert.userId }}</span>
                    @if (alert.paymentId) {
                      <span class="subtle break small">Pay: {{ alert.paymentId }}</span>
                    }
                  </td>
                  <td class="detail-cell">{{ alert.details || '—' }}</td>
                  <td class="nowrap">{{ alert.createdAt }}</td>
                  @if (isAdmin) {
                    <td>
                      @if (alert.status === 'OPEN') {
                        <div class="actions">
                          <button
                            type="button"
                            class="btn btn-ghost xs-btn"
                            [disabled]="busyId() === alert.id"
                            (click)="openResolveModal(alert, 'RESOLVED_SAFE')"
                          >
                            Mark Safe
                          </button>
                          <button
                            type="button"
                            class="btn btn-danger xs-btn"
                            [disabled]="busyId() === alert.id"
                            (click)="openResolveModal(alert, 'CONFIRMED_FRAUD')"
                          >
                            Confirm Fraud
                          </button>
                        </div>
                      } @else {
                        <span class="subtle small">Resolved</span>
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
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} alerts</span>
            <div class="pager-btns">
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasPrevious || loading()" (click)="goToPage(p.page - 1)">
                ← Prev
              </button>
              <button type="button" class="btn btn-ghost xs-btn" [disabled]="!p.hasNext || loading()" (click)="goToPage(p.page + 1)">
                Next →
              </button>
            </div>
          </div>
        }
      }
    </section>

    @if (pendingResolve(); as target) {
      <div class="modal-backdrop" (click)="closeResolveModal()">
        <div
          class="modal glass-card"
          role="dialog"
          aria-modal="true"
          aria-label="Resolve Risk Alert"
          (click)="$event.stopPropagation()"
        >
          <span
            class="pill mono"
            [class.pill-success]="target.status === 'RESOLVED_SAFE'"
            [class.pill-error]="target.status === 'CONFIRMED_FRAUD'"
          >
            {{ target.status }}
          </span>
          <h3>{{ target.status === 'RESOLVED_SAFE' ? 'Mark Alert Safe' : 'Confirm Fraud Alert' }}</h3>
          <p class="muted small mono">{{ target.alert.ruleCode }} · {{ target.alert.id }}</p>

          <div class="field">
            <label for="ra-note">Resolution Note (optional, max 500 chars)</label>
            <textarea
              id="ra-note"
              rows="3"
              maxlength="500"
              [ngModel]="resolveNote()"
              (ngModelChange)="resolveNote.set($event)"
              placeholder="Document investigation findings..."
            ></textarea>
          </div>

          <div class="modal-actions">
            <button type="button" class="btn btn-ghost" (click)="closeResolveModal()">Cancel</button>
            <button
              type="button"
              class="btn"
              [class.btn-primary]="target.status === 'RESOLVED_SAFE'"
              [class.btn-danger]="target.status === 'CONFIRMED_FRAUD'"
              [disabled]="busyId() === target.alert.id"
              (click)="confirmResolve()"
            >
              {{ busyId() === target.alert.id ? 'Saving…' : 'Confirm Resolution' }}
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
    .filters {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
      gap: 0.65rem;
      align-items: end;
    }
    .filter-btn {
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
      padding: 0.6rem 0.65rem;
      border-bottom: 1px solid var(--glass-border);
      vertical-align: top;
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .id-col {
      display: flex;
      flex-direction: column;
      gap: 0.15rem;
      min-width: 160px;
    }
    .detail-cell {
      font-family: var(--font-sans);
      min-width: 160px;
    }
    .break {
      word-break: break-all;
    }
    .nowrap {
      white-space: nowrap;
    }
    .small {
      font-size: 0.7rem;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.35rem;
    }
    .xs-btn {
      padding: 0.28rem 0.58rem;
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
export class RiskAlertsComponent implements OnInit {
  @Input() isAdmin = false;

  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  statusFilter: RiskAlertStatus | '' = 'OPEN';
  severityFilter: RiskSeverity | '' = '';
  ruleCodeFilter = '';
  userIdFilter = '';

  readonly loading = signal(false);
  readonly busyId = signal<string | null>(null);
  readonly alerts = signal<RiskAlertResponse[]>([]);
  readonly pageMeta = signal<PagedResponse<RiskAlertResponse> | null>(null);
  readonly pendingResolve = signal<{ alert: RiskAlertResponse; status: 'RESOLVED_SAFE' | 'CONFIRMED_FRAUD' } | null>(null);
  readonly resolveNote = signal('');

  ngOnInit(): void {
    this.load(0);
  }

  applyFilters(): void {
    this.load(0);
  }

  goToPage(page: number): void {
    this.load(page);
  }

  load(page: number): void {
    this.loading.set(true);
    this.adminService
      .listRiskAlerts({
        status: this.statusFilter,
        severity: this.severityFilter,
        ruleCode: this.ruleCodeFilter,
        userId: this.userIdFilter,
        page,
        size: 10,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.alerts.set(res.content);
          this.pageMeta.set(res);
        },
        error: () => this.loading.set(false),
      });
  }

  openResolveModal(alert: RiskAlertResponse, status: 'RESOLVED_SAFE' | 'CONFIRMED_FRAUD'): void {
    if (!this.isAdmin) {
      return;
    }
    this.resolveNote.set('');
    this.pendingResolve.set({ alert, status });
  }

  closeResolveModal(): void {
    this.pendingResolve.set(null);
    this.resolveNote.set('');
  }

  confirmResolve(): void {
    const target = this.pendingResolve();
    if (!this.isAdmin || !target) {
      return;
    }
    this.busyId.set(target.alert.id);
    const note = this.resolveNote().trim();
    this.adminService
      .resolveRiskAlert(target.alert.id, {
        status: target.status,
        ...(note ? { note } : {}),
      })
      .subscribe({
        next: (updated) => {
          this.busyId.set(null);
          this.alerts.update((list) =>
            list.map((a) => (a.id === updated.id ? updated : a))
          );
          this.closeResolveModal();
          this.toast.show('success', 'Alert Resolved', `Status updated to ${updated.status}.`);
        },
        error: () => this.busyId.set(null),
      });
  }
}
