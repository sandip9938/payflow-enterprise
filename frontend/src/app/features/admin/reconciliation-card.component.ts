import { Component, inject, signal } from '@angular/core';
import { ToastService } from '../../core/ui/toast.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { ReconciliationReport } from './models/admin.models';
import { AdminService } from './services/admin.service';

@Component({
  selector: 'pf-reconciliation-card',
  standalone: true,
  imports: [SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">DOUBLE-ENTRY INTEGRITY</span>
          <h3>Ledger Reconciliation Runner</h3>
          <p class="muted subtitle">
            Verifies <code class="mono">SUM(DEBIT) == SUM(CREDIT)</code> per currency, per journal, and checks cached wallet balances against ledger history.
          </p>
        </div>
        <button type="button" class="btn btn-primary" (click)="run()" [disabled]="running()">
          {{ running() ? 'Reconciling…' : 'Run Reconciliation' }}
        </button>
      </div>

      @if (running() && !report()) {
        <pf-skeleton variant="card" label="Running reconciliation" />
        <pf-skeleton variant="table" [rows]="3" label="Calculating currency totals" />
      } @else {
        @if (report(); as r) {
        <div class="summary-bar">
          <span
            class="pill mono status-badge"
            [class.pill-success]="r.status === 'HEALTHY'"
            [class.pill-error]="r.status !== 'HEALTHY'"
          >
            {{ r.status === 'HEALTHY' ? 'HEALTHY' : 'DRIFT DETECTED' }}
          </span>
          <span class="mono muted meta">Checked at {{ r.checkedAt }}</span>
        </div>

        <div class="kpi-grid mono">
          <div class="kpi glass-panel">
            <span class="subtle small">Currencies Checked</span>
            <strong>{{ r.currenciesChecked }}</strong>
          </div>
          <div class="kpi glass-panel">
            <span class="subtle small">Journals Checked</span>
            <strong>{{ r.journalsChecked }}</strong>
          </div>
          <div class="kpi glass-panel">
            <span class="subtle small">Accounts Checked</span>
            <strong>{{ r.accountsChecked }}</strong>
          </div>
          <div class="kpi glass-panel">
            <span class="subtle small">Discrepancies</span>
            <strong [class.danger]="r.discrepancies.length > 0">{{ r.discrepancies.length }}</strong>
          </div>
        </div>

        @if (r.currencySummaries.length > 0) {
          <div class="table-wrap">
            <h4>Currency Totals</h4>
            <table>
              <thead>
                <tr>
                  <th>Currency</th>
                  <th class="num">SUM(DEBIT)</th>
                  <th class="num">SUM(CREDIT)</th>
                  <th class="num">Difference</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody class="mono">
                @for (cs of r.currencySummaries; track cs.currency) {
                  <tr>
                    <td><strong>{{ cs.currency }}</strong></td>
                    <td class="num">{{ cs.totalDebits }}</td>
                    <td class="num">{{ cs.totalCredits }}</td>
                    <td class="num" [class.danger]="!cs.balanced">{{ cs.difference }}</td>
                    <td>
                      <span
                        class="pill"
                        [class.pill-success]="cs.balanced"
                        [class.pill-error]="!cs.balanced"
                      >
                        {{ cs.balanced ? 'BALANCED' : 'IMBALANCED' }}
                      </span>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }

        @if (r.discrepancies.length > 0) {
          <div class="table-wrap drift-wrap">
            <h4>Discrepancy Report</h4>
            <table>
              <thead>
                <tr>
                  <th>Type</th>
                  <th>Currency</th>
                  <th>Reference / Entity</th>
                  <th class="num">Expected</th>
                  <th class="num">Actual</th>
                  <th class="num">Diff</th>
                  <th>Detail</th>
                </tr>
              </thead>
              <tbody class="mono">
                @for (d of r.discrepancies; track (d.entityId ?? '') + d.type + $index) {
                  <tr>
                    <td><span class="pill pill-error">{{ d.type }}</span></td>
                    <td>{{ d.currency }}</td>
                    <td class="break">{{ d.referenceCode || d.entityId || '—' }}</td>
                    <td class="num">{{ d.expected }}</td>
                    <td class="num">{{ d.actual }}</td>
                    <td class="num danger">{{ d.difference }}</td>
                    <td class="detail-cell">{{ d.detail }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        } @else {
          <p class="ok-note mono">Zero imbalances or cached account balance drift detected.</p>
        }
        } @else {
          <p class="muted empty">Click <strong>Run Reconciliation</strong> to execute an on-demand ledger audit.</p>
        }
      }
    </section>
  `,
  styles: `
    .card {
      padding: 1.4rem 1.5rem;
      display: flex;
      flex-direction: column;
      gap: 1rem;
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
    h4 {
      margin: 0 0 0.55rem;
      font-size: 0.88rem;
      color: var(--text-secondary);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    .subtitle {
      margin: 0;
      font-size: 0.84rem;
      max-width: 62ch;
    }
    .summary-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.75rem;
    }
    .status-badge {
      font-size: 0.78rem;
      padding: 0.3rem 0.78rem;
    }
    .meta {
      font-size: 0.75rem;
    }
    .kpi-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
      gap: 0.75rem;
    }
    .kpi {
      padding: 0.8rem 0.95rem;
      display: flex;
      flex-direction: column;
      gap: 0.25rem;
    }
    .kpi strong {
      font-size: 1.35rem;
    }
    .small {
      font-size: 0.72rem;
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
    .danger {
      color: var(--status-error-fg);
      font-weight: 700;
    }
    .break {
      word-break: break-all;
    }
    .detail-cell {
      font-family: var(--font-sans);
      min-width: 180px;
    }
    .ok-note {
      margin: 0;
      padding: 0.75rem 0.9rem;
      border-radius: var(--radius-sm);
      background: var(--status-success-bg);
      border: 1px solid var(--status-success-border);
      color: var(--status-success-fg);
      font-size: 0.8rem;
    }
    .empty {
      margin: 0.3rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class ReconciliationCardComponent {
  private readonly adminService = inject(AdminService);
  private readonly toast = inject(ToastService);

  readonly running = signal(false);
  readonly report = signal<ReconciliationReport | null>(null);

  run(): void {
    this.running.set(true);
    this.adminService.runReconciliation().subscribe({
      next: (res) => {
        this.running.set(false);
        this.report.set(res);
        this.toast.show(
          res.status === 'HEALTHY' ? 'success' : 'warn',
          res.status === 'HEALTHY' ? 'Reconciliation Healthy' : 'Drift Detected',
          `${res.journalsChecked} journals and ${res.accountsChecked} accounts checked.`
        );
      },
      error: () => this.running.set(false),
    });
  }
}
