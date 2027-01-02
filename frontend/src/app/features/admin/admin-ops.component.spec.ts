import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '../../core/auth/auth.service';
import { ToastService } from '../../core/ui/toast.service';
import { AccountSummary, PagedResponse } from '../wallet/models/wallet.models';
import { AdminOpsComponent } from './admin-ops.component';
import { AdminKycProfileResponse, RiskAlertResponse, SettlementResponse } from './models/admin.models';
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

const MOCK_KYC: AdminKycProfileResponse = {
  id: 'kyc-1',
  userId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  tier: 'TIER_0',
  status: 'PENDING',
  documentType: 'PASSPORT',
  documentLast4: '4567',
  verifiedBy: null,
  verifiedAt: null,
  rejectionReason: null,
  createdAt: '2027-01-01T00:00:00Z',
  updatedAt: '2027-01-01T00:00:00Z',
  limits: { maxSingleTransaction: 1000, maxDailyTransfer: 2000, maxSingleDeposit: 5000 },
};

const MOCK_SETTLEMENT: SettlementResponse = {
  id: 'stl-1',
  merchantId: 'mrc-1',
  sourceAccountId: 'acct-mrc',
  journalId: 'jrn-1',
  amount: '150.0000',
  currency: 'INR',
  bankReference: 'HDFC-1',
  status: 'REQUESTED',
  reviewedBy: null,
  createdAt: '2027-01-01T00:00:00Z',
  updatedAt: '2027-01-01T00:00:00Z',
};

function paged<T>(content: T[]): PagedResponse<T> {
  return {
    content,
    page: 0,
    size: 20,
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
    listAccounts: vi.fn(() => of(paged([MOCK_ACCOUNT]))),
    getAccount: vi.fn(() => of(MOCK_ACCOUNT)),
    updateAccountStatus: vi.fn(),
    listKycProfiles: vi.fn(() => of(paged([MOCK_KYC]))),
    decideKyc: vi.fn(),
    listSettlements: vi.fn(() => of(paged([MOCK_SETTLEMENT]))),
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

    component.activeTab.set('risk');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('VELOCITY_BURST');
    expect(fixture.nativeElement.textContent).not.toContain('Mark Safe');
    expect(fixture.nativeElement.textContent).not.toContain('Confirm Fraud');

    component.activeTab.set('accounts');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('PFW-0001-0099');
    (fixture.nativeElement.querySelector('tbody tr') as HTMLTableRowElement).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Freeze (FROZEN)');
    expect(fixture.nativeElement.textContent).not.toContain('Unfreeze (ACTIVE)');
    expect(fixture.nativeElement.textContent).not.toContain('Close (CLOSED)');

    component.activeTab.set('kyc');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('PASSPORT ••••4567');
    const kycButtons = Array.from(fixture.nativeElement.querySelectorAll('button'))
      .map((btn) => (btn as HTMLButtonElement).textContent?.trim() ?? '');
    expect(kycButtons.some((label) => label.startsWith('Approve ('))).toBe(false);
    expect(kycButtons).not.toContain('Reject');

    component.activeTab.set('settlements');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('stl-1');
    const settlementButtons = Array.from(fixture.nativeElement.querySelectorAll('button'))
      .map((btn) => (btn as HTMLButtonElement).textContent?.trim() ?? '');
    expect(settlementButtons).not.toContain('Mark PAID');
    expect(settlementButtons).not.toContain('Approve');
    expect(settlementButtons).not.toContain('Reject');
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
    expect(fixture.nativeElement.textContent).toContain('Approve (TIER_1)');
    expect(fixture.nativeElement.textContent).toContain('Reject');

    component.activeTab.set('settlements');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Mark PAID');
  });
});
