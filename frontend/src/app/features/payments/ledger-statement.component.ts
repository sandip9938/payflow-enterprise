import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { toUtcIso } from '../admin/audit-logs.component';
import {
  AccountSummary,
  LedgerDirection,
  LedgerStatementEntry,
  PagedResponse,
} from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { SkeletonComponent } from '../../shared/components/skeleton/skeleton.component';
import { serializeLedgerToCsv } from './payments.utils';

@Component({
  selector: 'pf-ledger-statement',
  standalone: true,
  imports: [FormsModule, SkeletonComponent],
  template: `
    <section class="glass-card card">
      <div class="card-head">
        <div>
          <span class="pill mono">APPEND-ONLY STATEMENT</span>
          <h3>Immutable Double-Entry Ledger</h3>
          <p class="muted subtitle">
            Exact <code class="mono">NUMERIC(19,4)</code> running <code class="mono">balanceAfter</code> ordered newest first (<code class="mono">created_at DESC, id DESC</code>).
          </p>
        </div>
        <button
          type="button"
          class="btn btn-ghost"
          [disabled]="entries().length === 0"
          (click)="exportCsv()"
        >
          Export CSV ↓
        </button>
      </div>

      <form class="filters" (ngSubmit)="applyFilters()">
        <div class="field">
          <label for="ls-account">Account</label>
          <select id="ls-account" name="accountId" [(ngModel)]="selectedAccountId" (ngModelChange)="load(0)">
            @for (acct of accounts(); track acct.id) {
              <option [value]="acct.id">{{ acct.accountNumber }} ({{ acct.currency }})</option>
            }
          </select>
        </div>
        <div class="field">
          <label for="ls-direction">Direction</label>
          <select id="ls-direction" name="direction" [(ngModel)]="direction">
            <option value="">All Directions</option>
            <option value="CREDIT">CREDIT</option>
            <option value="DEBIT">DEBIT</option>
          </select>
        </div>
        <div class="field">
          <label for="ls-from">From (UTC)</label>
          <input id="ls-from" name="from" type="datetime-local" [(ngModel)]="fromLocal" />
        </div>
        <div class="field">
          <label for="ls-to">To (UTC)</label>
          <input id="ls-to" name="to" type="datetime-local" [(ngModel)]="toLocal" />
        </div>
        <div class="field">
          <label for="ls-size">Page Size</label>
          <select id="ls-size" name="size" [(ngModel)]="pageSize">
            <option [ngValue]="20">20</option>
            <option [ngValue]="50">50</option>
            <option [ngValue]="100">100 (max)</option>
          </select>
        </div>
        <button type="submit" class="btn btn-primary filter-btn" [disabled]="loading() || !selectedAccountId">
          {{ loading() ? 'Loading…' : 'Apply' }}
        </button>
      </form>

      @if (loading() && entries().length === 0) {
        <pf-skeleton variant="table" [rows]="5" label="Loading ledger statement" />
      } @else if (entries().length === 0) {
        <p class="muted empty">No ledger entries match the selected filters.</p>
      } @else {
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Timestamp</th>
                <th>Reference</th>
                <th>Type</th>
                <th>Direction</th>
                <th class="num">Amount</th>
                <th class="num">Balance After</th>
                <th>Description</th>
              </tr>
            </thead>
            <tbody class="mono">
              @for (entry of entries(); track entry.id) {
                <tr>
                  <td class="nowrap">{{ entry.createdAt }}</td>
                  <td class="break">{{ entry.referenceCode }}</td>
                  <td>{{ entry.txType }}</td>
                  <td>
                    <span
                      class="pill"
                      [class.pill-success]="entry.direction === 'CREDIT'"
                      [class.pill-error]="entry.direction === 'DEBIT'"
                    >
                      {{ entry.direction }}
                    </span>
                  </td>
                  <td class="num">{{ entry.currency }} {{ entry.amount }}</td>
                  <td class="num strong">{{ entry.currency }} {{ entry.balanceAfter }}</td>
                  <td class="desc-cell">{{ entry.description || '—' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>

        @if (pageMeta(); as p) {
          <div class="pager mono">
            <span class="subtle small">Page {{ p.page + 1 }} of {{ p.totalPages || 1 }} · {{ p.totalElements }} entries</span>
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
    .strong {
      font-weight: 700;
    }
    .nowrap {
      white-space: nowrap;
    }
    .break {
      word-break: break-all;
    }
    .desc-cell {
      font-family: var(--font-sans);
      min-width: 140px;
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
    .small {
      font-size: 0.72rem;
    }
    .empty {
      margin: 0.25rem 0 0;
      font-size: 0.86rem;
    }
  `,
})
export class LedgerStatementComponent implements OnInit {
  private readonly walletService = inject(WalletService);

  selectedAccountId = '';
  direction: LedgerDirection | '' = '';
  fromLocal = '';
  toLocal = '';
  pageSize = 20;

  readonly loading = signal(false);
  readonly accounts = signal<AccountSummary[]>([]);
  readonly entries = signal<LedgerStatementEntry[]>([]);
  readonly pageMeta = signal<PagedResponse<LedgerStatementEntry> | null>(null);

  ngOnInit(): void {
    this.walletService.listAccounts().subscribe({
      next: (accts) => {
        this.accounts.set(accts);
        const primary = accts.find((a) => a.accountType === 'PERSONAL') ?? accts[0];
        if (primary) {
          this.selectedAccountId = primary.id;
          this.load(0);
        }
      },
      error: () => {},
    });
  }

  applyFilters(): void {
    this.load(0);
  }

  load(page: number): void {
    if (!this.selectedAccountId) {
      return;
    }
    this.loading.set(true);
    const boundedSize = Math.min(100, Math.max(1, Number(this.pageSize) || 20));
    this.walletService
      .getAccountLedger(this.selectedAccountId, {
        direction: this.direction || undefined,
        from: toUtcIso(this.fromLocal),
        to: toUtcIso(this.toLocal),
        page,
        size: boundedSize,
      })
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          this.entries.set(res.content);
          this.pageMeta.set(res);
        },
        error: () => this.loading.set(false),
      });
  }

  exportCsv(): void {
    const csv = serializeLedgerToCsv(this.entries());
    const acct = this.accounts().find((a) => a.id === this.selectedAccountId);
    const label = (acct?.accountNumber || 'account').replace(/[^A-Za-z0-9_-]/g, '-');
    const datePart = new Date().toISOString().slice(0, 10);
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `payflow-statement-${label}-${datePart}.csv`;
    link.click();
    URL.revokeObjectURL(url);
  }
}
