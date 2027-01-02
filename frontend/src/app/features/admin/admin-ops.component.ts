import { Component, computed, inject, signal } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';
import { OpenApiModalComponent } from '../../shared/components/openapi-modal.component';
import { AccountControlsComponent } from './account-controls.component';
import { AuditLogsComponent } from './audit-logs.component';
import { KycQueueComponent } from './kyc-queue.component';
import { ReconciliationCardComponent } from './reconciliation-card.component';
import { RiskAlertsComponent } from './risk-alerts.component';
import { SettlementQueueComponent } from './settlement-queue.component';

type AdminTab = 'recon' | 'risk' | 'audit' | 'accounts' | 'kyc' | 'settlements';

interface AdminTabDef {
  id: AdminTab;
  label: string;
}

const ADMIN_TABS: readonly AdminTabDef[] = [
  { id: 'recon', label: 'Reconciliation' },
  { id: 'risk', label: 'Risk Alerts' },
  { id: 'audit', label: 'Audit Logs' },
  { id: 'accounts', label: 'Accounts' },
  { id: 'kyc', label: 'KYC Queue' },
  { id: 'settlements', label: 'Settlements' },
];

@Component({
  selector: 'pf-admin-ops',
  standalone: true,
  imports: [
    ReconciliationCardComponent,
    RiskAlertsComponent,
    AuditLogsComponent,
    AccountControlsComponent,
    KycQueueComponent,
    SettlementQueueComponent,
    OpenApiModalComponent,
  ],
  template: `
    <div class="ops-wrap">
      <section class="glass-card header-bar">
        <div>
          <div class="badge-row">
            <span class="pill pill-accent mono">OPS &amp; COMPLIANCE CENTER</span>
            <span
              class="pill mono"
              [class.pill-success]="isAdmin()"
              [class.pill-warn]="!isAdmin()"
            >
              {{ isAdmin() ? 'ROLE_ADMIN · WRITE ENABLED' : 'ROLE_AUDITOR · READ-ONLY MODE' }}
            </span>
          </div>
          <h2>Admin &amp; Auditor Operations</h2>
          <p class="muted subtitle">
            @if (isAdmin()) {
              Execute ledger reconciliation, resolve risk alerts, freeze/unfreeze accounts, approve/reject KYC submissions, decide settlement payouts, and query immutable audit logs.
            } @else {
              Read-only compliance access enabled: you can run reconciliation and inspect accounts, risk alerts, and immutable audit logs. All mutation controls are disabled.
            }
          </p>
        </div>

        <button type="button" class="btn btn-ghost" (click)="openApiModalOpen.set(true)">
          OpenAPI Explorer
        </button>
      </section>

      <div class="tab-bar" role="tablist" aria-label="Admin operations sections">
        @for (tab of tabs; track tab.id) {
          <button
            type="button"
            role="tab"
            class="tab-btn"
            [class.active]="activeTab() === tab.id"
            [attr.aria-selected]="activeTab() === tab.id"
            (click)="activeTab.set(tab.id)"
          >
            {{ tab.label }}
          </button>
        }
      </div>

      @switch (activeTab()) {
        @case ('recon') {
          <pf-reconciliation-card />
        }
        @case ('risk') {
          <pf-risk-alerts [isAdmin]="isAdmin()" />
        }
        @case ('audit') {
          <pf-audit-logs />
        }
        @case ('accounts') {
          <pf-account-controls [isAdmin]="isAdmin()" />
        }
        @case ('kyc') {
          <pf-kyc-queue [isAdmin]="isAdmin()" />
        }
        @case ('settlements') {
          <pf-settlement-queue [isAdmin]="isAdmin()" />
        }
      }
    </div>

    <pf-openapi-modal [open]="openApiModalOpen()" (close)="openApiModalOpen.set(false)" />
  `,
  styles: `
    .ops-wrap {
      display: flex;
      flex-direction: column;
      gap: 1.15rem;
    }
    .header-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: flex-start;
      gap: 1rem;
      padding: 1.4rem 1.5rem;
    }
    .badge-row {
      display: flex;
      flex-wrap: wrap;
      gap: 0.45rem;
    }
    .header-bar h2 {
      margin: 0.5rem 0 0.25rem;
      font-size: 1.4rem;
    }
    .subtitle {
      margin: 0;
      font-size: 0.86rem;
      max-width: 64ch;
    }
    .tab-bar {
      display: flex;
      flex-wrap: wrap;
      align-self: flex-start;
      padding: 0.25rem;
      border-radius: var(--radius-pill);
      background: var(--bg-input);
      border: 1px solid var(--glass-border);
      gap: 0.25rem;
    }
    .tab-btn {
      padding: 0.45rem 0.95rem;
      border-radius: var(--radius-pill);
      border: 0;
      background: transparent;
      color: var(--text-secondary);
      font-weight: 600;
      font-size: 0.82rem;
      cursor: pointer;
      white-space: nowrap;
    }
    .tab-btn.active {
      background: var(--accent-soft);
      color: var(--text-primary);
    }
  `,
})
export class AdminOpsComponent {
  private readonly authService = inject(AuthService);

  readonly tabs = ADMIN_TABS;
  readonly activeTab = signal<AdminTab>('recon');
  readonly openApiModalOpen = signal(false);

  readonly isAdmin = computed(() => this.authService.hasRole('ROLE_ADMIN'));
}
