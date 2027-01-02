import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { PagedResponse } from '../wallet/models/wallet.models';
import { AuditLogResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';

export function toUtcIso(raw: string): string | undefined {
  const trimmed = raw.trim();
  if (!trimmed) {
    return undefined;
  }
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:\d{2})$/.test(trimmed)) {
    return trimmed;
  }
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(trimmed)) {
    return `${trimmed}:00Z`;
  }
  if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}$/.test(trimmed)) {
    return `${trimmed}Z`;
  }
  return trimmed;
}

@Component({
  selector: 'pf-audit-logs',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">APPEND-ONLY COMPLIANCE LOG</span>
          <h3>Immutable Audit Logs</h3>
          <p class="muted subtitle">
            Strictly read-only query of <code class="mono">audit_logs</code> across identity, wallet, payment, and merchant actions. Sensitive fields are masked server-side.
          </p>
        </div>
        <span class="pill pill-accent mono">READ-ONLY</span>
      </div>

      <form class="filters" (ngSubmit)="applyFilters()">
        <div class="field">
          <label for="al-actor">Actor User ID</label>
          <input id="al-actor" name="actorUserId" type="text" class="mono" [(ngModel)]="actorUserId" placeholder="UUID" />
        </div>
        <div class="field">
          <label for="al-action">Action</label>
          <input id="al-action" name="action" type="text" class="mono" [(ngModel)]="action" placeholder="ACCOUNT_STATUS_CHANGED" />
        </div>
        <div class="field">
          <label for="al-entity">Entity Type</label>
          <input id="al-entity" name="entityType" type="text" class="mono" [(ngModel)]="entityType" placeholder="ACCOUNT / KYC_PROFILE" />
        </div>
        <div class="field">
          <label for="al-corr">Correlation ID</label>
          <input id="al-corr" name="correlationId" type="text" class="mono" [(ngModel)]="correlationId" placeholder="Trace correlation ID" />
        </div>
        <div class="field">
          <label for="al-from">From (UTC)</label>
          <input id="al-from" name="from" type="datetime-local" [(ngModel)]="fromLocal" />
        </div>
        <div class="field">
          <label for="al-to">To (UTC)</label>
          <input id="al-to" name="to" type="datetime-local" [(ngModel)]="toLocal" />
        </div>
        <div class="filter-actions">
          <button type="submit" class="btn btn-primary" [disabled]="loading()">
            {{ loading() ? 'Searching…' : 'Apply Filters' }}
          </button>
          <button type="button" class="btn btn-ghost" (click)="clearFilters()">Reset</button>
        </div>
      </form>

      @if (loading() && logs().length === 0) {
        <pf-skeleton variant="table" [rows]="5" label="Loading audit logs" />
      } @else if (logs().length === 0) {
        <p class="muted empty">No audit log entries match the selected filters.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Timestamp</th>
                <th>Action</th>
                <th>Entity</th>
                <th>Actor</th>
                <th>Correlation ID</th>
                <th>Metadata</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (log of logs(); track log.id) {
                <tr>
                  <td class="nowrap">{{ log.createdAt }}</td>
                  <td><span class="pill pill-accent">{{ log.action }}</span></td>
                  <td>
                    <div class="stack">
                      <strong>{{ log.entityType }}</strong>
                      <span class="subtle small break">{{ log.entityId || '—' }}</span>
                    </div>
                  </td>
                  <td>
                    <div class="stack">
                      <span>{{ log.actorRole || 'SYSTEM' }}</span>
                      <span class="subtle small break">{{ log.actorUserId || '—' }}</span>
                    </div>
                  </td>
                  <td>
                    @if (log.correlationId) {
                      <button
                        type="button"
                        class="corr-btn mono"
                        (click)="copyCorrelation(log.correlationId)"
                        title="Click to copy correlationId"
                      >
                        {{ log.correlationId }}
                      </button>
                    } @else {
                      <span class="subtle">—</span>
                    }
                  </td>
                  <td class="meta-cell">{{ log.metadata || '—' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>

        @if (pageMeta(); as p) {
          <div class="pager mono">
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} entries</span>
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
      grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
      gap: 0.65rem;
      align-items: end;
    }
    .filter-actions {
      display: flex;
      gap: 0.5rem;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 0.74rem;
    }
    th,
    td {
      text-align: left;
      padding: 0.58rem 0.65rem;
      border-bottom: 1px solid var(--glass-border);
      vertical-align: top;
    }
    th {
      color: var(--text-muted);
      font-weight: 600;
    }
    .stack {
      display: flex;
      flex-direction: column;
      gap: 0.12rem;
      min-width: 130px;
    }
    .nowrap {
      white-space: nowrap;
    }
    .break {
      word-break: break-all;
    }
    .small {
      font-size: 0.68rem;
    }
    .corr-btn {
      padding: 0.18rem 0.45rem;
      border-radius: 5px;
      border: 1px solid var(--glass-border);
      background: var(--bg-input);
      color: var(--accent-secondary);
      font-size: 0.7rem;
      cursor: pointer;
      word-break: break-all;
      text-align: left;
    }
    .meta-cell {
      max-width: 240px;
      word-break: break-word;
      color: var(--text-secondary);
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
      padding: 0.28rem 0.58rem;
      font-size: 0.7rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class AuditLogsComponent implements OnInit {
  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  actorUserId = '';
  action = '';
  entityType = '';
  correlationId = '';
  fromLocal = '';
  toLocal = '';

  readonly loading = signal(false);
  readonly logs = signal<AuditLogResponse[]>([]);
  readonly pageMeta = signal<PagedResponse<AuditLogResponse> | null>(null);

  ngOnInit(): void {
    this.load(0);
  }

  applyFilters(): void {
    this.load(0);
  }

  clearFilters(): void {
    this.actorUserId = '';
    this.action = '';
    this.entityType = '';
    this.correlationId = '';
    this.fromLocal = '';
    this.toLocal = '';
    this.load(0);
  }

  goToPage(page: number): void {
    this.load(page);
  }

  load(page: number): void {
    this.loading.set(true);
    this.adminService
      .listAuditLogs({
        actorUserId: this.actorUserId,
        action: this.action,
        entityType: this.entityType,
        correlationId: this.correlationId,
        from: toUtcIso(this.fromLocal),
        to: toUtcIso(this.toLocal),
        page,
        size: 20,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.logs.set(res.content);
          this.pageMeta.set(res);
        },
        error: () => this.loading.set(false),
      });
  }

  copyCorrelation(correlationId: string): void {
    navigator.clipboard?.writeText(correlationId).catch(() => {});
    this.toast.show('info', 'Copied', 'Correlation ID copied to clipboard.');
  }
}
