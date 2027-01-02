import { By } from '@angular/platform-browser';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '../../core/auth/auth.service';
import { ToastService } from '../../core/ui/toast.service';
import { AccountSummary, PagedResponse } from '../wallet/models/wallet.models';
import { AccountControlsComponent } from './account-controls.component';
import { AdminOpsComponent } from './admin-ops.component';
import { RiskAlertResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';

const MOCK_ALERT: RiskAlertResponse = {
  id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  paymentId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  userId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  ruleCode: 'VELOCITY_BURST',
  severity: 'HIGH',
  status: 'OPEN',
  details: '6 transfers in 60s',
  reviewedBy: null,
  reviewedAt: null,
  createdAt: '2027-01-02T10:00:00Z',
};

const MOCK_ACCOUNT: AccountSummary = {
  id: '11111111-1111-4111-8111-111111111111',
  accountNumber: 'PFW-0001-0099',
  ownerUserId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  merchantId: null,
  accountType: 'PERSONAL',
  currency: 'INR',
  balance: '500.0000',
  status: 'ACTIVE',
  version: 2,
  createdAt: '2027-01-01T00:00:00Z',
};

function paged<T>(content: T[]): PagedResponse<T> {
  return {
    content,
    page: 0,
    size: 10,
    totalElements: content.length,
    totalPages: content.length > 0 ? 1 : 0,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
  };
}

function setupOps(isAdminRole: boolean) {
  const adminMock = {
    runReconciliation: vi.fn(),
    listRiskAlerts: vi.fn(() => of(paged([MOCK_ALERT]))),
    resolveRiskAlert: vi.fn(),
    listAuditLogs: vi.fn(() => of(paged([]))),
    getAccount: vi.fn(() => of(MOCK_ACCOUNT)),
    updateAccountStatus: vi.fn(),
    decideKyc: vi.fn(),
    decideSettlement: vi.fn(),
  };

  TestBed.configureTestingModule({
    imports: [AdminOpsComponent],
    providers: [
      { provide: AuthService, useValue: { hasRole: (r: string) => isAdminRole && r === 'ROLE_ADMIN' } },
      { provide: AdminService, useValue: adminMock },
      { provide: ToastService, useValue: { show: vi.fn() } },
    ],
  });

  const fixture = TestBed.createComponent(AdminOpsComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, adminMock };
}

describe('AdminOpsComponent RBAC', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('hides all mutation controls when signed in as ROLE_AUDITOR', () => {
    const { fixture, component } = setupOps(false);

    expect(component.isAdmin()).toBe(false);
    expect(fixture.nativeElement.textContent).toContain('ROLE_AUDITOR · READ-ONLY MODE');

    // Risk Alerts tab
    component.activeTab.set('risk');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('VELOCITY_BURST');
    expect(fixture.nativeElement.textContent).not.toContain('Mark Safe');
    expect(fixture.nativeElement.textContent).not.toContain('Confirm Fraud');

    // Accounts tab
    component.activeTab.set('accounts');
    fixture.detectChanges();
    const acctComp = fixture.debugElement.query(By.directive(AccountControlsComponent))
      .componentInstance as AccountControlsComponent;
    acctComp.accountIdInput = MOCK_ACCOUNT.id;
    acctComp.lookup();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('PFW-0001-0099');
    expect(fixture.nativeElement.textContent).not.toContain('Freeze (FROZEN)');
    expect(fixture.nativeElement.textContent).not.toContain('Unfreeze (ACTIVE)');
    expect(fixture.nativeElement.textContent).not.toContain('Close (CLOSED)');

    // KYC tab
    component.activeTab.set('kyc');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Add to Queue');

    // Settlements tab
    component.activeTab.set('settlements');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Mark PAID');
    expect(fixture.nativeElement.textContent).not.toContain('Reject & Reverse to Wallet');
  });

  it('shows mutation controls when signed in as ROLE_ADMIN', () => {
    const { fixture, component } = setupOps(true);

    expect(component.isAdmin()).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('ROLE_ADMIN · WRITE ENABLED');

    component.activeTab.set('risk');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Mark Safe');
    expect(fixture.nativeElement.textContent).toContain('Confirm Fraud');

    component.activeTab.set('kyc');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Add to Queue');

    component.activeTab.set('settlements');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Mark PAID');
  });
});
