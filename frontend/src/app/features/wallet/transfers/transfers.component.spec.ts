import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, ParamMap, convertToParamMap } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { RoleName } from '../../../core/auth/auth.models';
import { AuthService } from '../../../core/auth/auth.service';
import { ErrorStateService } from '../../../core/http/error-state.service';
import { ToastService } from '../../../core/ui/toast.service';
import { AccountSummary, DepositResponse, TransferResponse } from '../models/wallet.models';
import { WalletService } from '../services/wallet.service';
import { TransfersComponent } from './transfers.component';

const MOCK_ACCOUNT: AccountSummary = {
  id: '11111111-1111-4111-8111-111111111111',
  accountNumber: 'PFW-0001-0001',
  ownerUserId: 'user-1',
  merchantId: null,
  accountType: 'PERSONAL',
  currency: 'INR',
  balance: '1000.0000',
  status: 'ACTIVE',
  version: 1,
  createdAt: '2027-01-01T00:00:00Z',
};

const MOCK_DEPOSIT_RESPONSE: DepositResponse = {
  id: 'dep-1',
  externalRef: 'EXT-DEP-1',
  paymentType: 'DEPOSIT',
  sourceAccountId: 'sys-clearing',
  destinationAccountId: MOCK_ACCOUNT.id,
  journalId: 'jrn-dep-1',
  amount: 500,
  feeAmount: 0,
  currency: 'INR',
  status: 'SUCCEEDED',
  newBalance: 1500,
  createdAt: '2027-01-07T08:00:00Z',
};

const MOCK_TRANSFER_RESPONSE: TransferResponse = {
  id: 'trf-1',
  externalRef: 'EXT-TRF-1',
  paymentType: 'P2P_TRANSFER',
  sourceAccountId: MOCK_ACCOUNT.id,
  destinationAccountId: '22222222-2222-4222-8222-222222222222',
  journalId: 'jrn-trf-1',
  amount: 100,
  feeAmount: 0,
  totalDebited: 100,
  currency: 'INR',
  status: 'SUCCEEDED',
  newSourceBalance: 900,
  createdAt: '2027-01-07T08:05:00Z',
};

function setupComponent(roles: RoleName[], initialTab?: string) {
  const queryParams$ = new BehaviorSubject<ParamMap>(
    convertToParamMap(initialTab ? { tab: initialTab } : {})
  );
  const authMock = {
    hasAnyRole: (allowed: readonly RoleName[]) => allowed.some((role) => roles.includes(role)),
  };
  const walletMock = {
    listAccounts: vi.fn(() => of([MOCK_ACCOUNT])),
    deposit: vi.fn(() => of(MOCK_DEPOSIT_RESPONSE)),
    transfer: vi.fn(() => of(MOCK_TRANSFER_RESPONSE)),
  };
  const errorMock = {
    clear: vi.fn(),
  };
  const toastMock = {
    show: vi.fn(),
  };

  TestBed.configureTestingModule({
    imports: [TransfersComponent],
    providers: [
      { provide: ActivatedRoute, useValue: { queryParamMap: queryParams$.asObservable() } },
      { provide: AuthService, useValue: authMock },
      { provide: WalletService, useValue: walletMock },
      { provide: ErrorStateService, useValue: errorMock },
      { provide: ToastService, useValue: toastMock },
    ],
  });

  const fixture = TestBed.createComponent(TransfersComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, queryParams$, walletMock, errorMock };
}

describe('TransfersComponent', () => {
  beforeEach(() => {
    TestBed.resetTestingModule();
  });

  it('clears receipt and regenerates UUID v4 key when clicking Regenerate after a deposit', () => {
    const { fixture, component, errorMock } = setupComponent(['ROLE_USER'], 'deposit');
    const initialKey = component.depositKey.key();

    component.submitDeposit();
    fixture.detectChanges();

    expect(component.lastDepositResult()).toEqual(MOCK_DEPOSIT_RESPONSE);
    expect(fixture.nativeElement.querySelector('.result-box')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Replay Same Key');

    const regenBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (btn) => (btn as HTMLButtonElement).textContent?.trim() === 'Regenerate'
    ) as HTMLButtonElement;
    expect(regenBtn).toBeDefined();
    regenBtn.click();
    fixture.detectChanges();

    expect(component.depositKey.key()).not.toBe(initialKey);
    expect(component.depositKey.lastStatus()).toBe('idle');
    expect(component.lastDepositResult()).toBeNull();
    expect(errorMock.clear).toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('.result-box')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Replay Same Key');
  });

  it('clears receipt and regenerates UUID v4 key on resetTransferIntent()', () => {
    const { fixture, component } = setupComponent(['ROLE_USER'], 'transfer');
    const initialKey = component.transferKey.key();

    component.transferForm.setValue({
      destinationAccountId: '22222222-2222-4222-8222-222222222222',
      amount: '100.00',
      description: 'Lunch',
    });
    component.submitTransfer();
    fixture.detectChanges();

    expect(component.lastTransferResult()).toEqual(MOCK_TRANSFER_RESPONSE);
    expect(fixture.nativeElement.textContent).toContain('Replay Same Key');

    component.resetTransferIntent();
    fixture.detectChanges();

    expect(component.transferKey.key()).not.toBe(initialKey);
    expect(component.transferKey.lastStatus()).toBe('idle');
    expect(component.lastTransferResult()).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Replay Same Key');
  });

  it('reactively switches activeTab when queryParamMap emits after init', () => {
    const { fixture, component, queryParams$ } = setupComponent(['ROLE_USER'], 'transfer');
    expect(component.activeTab()).toBe('transfer');

    queryParams$.next(convertToParamMap({ tab: 'deposit' }));
    fixture.detectChanges();
    expect(component.activeTab()).toBe('deposit');

    queryParams$.next(convertToParamMap({ tab: 'transfer' }));
    fixture.detectChanges();
    expect(component.activeTab()).toBe('transfer');
  });

  it('defaults ROLE_ADMIN-only callers to deposit tab and hides transfer tab', () => {
    const { fixture, component, queryParams$ } = setupComponent(['ROLE_ADMIN'], 'transfer');

    expect(component.canTransfer()).toBe(false);
    expect(component.canDeposit()).toBe(true);
    expect(component.activeTab()).toBe('deposit');

    const tabsText = fixture.nativeElement.querySelector('.tab-bar')?.textContent ?? '';
    expect(tabsText).toContain('Simulated Top-Up');
    expect(tabsText).not.toContain('Send P2P Transfer');

    component.switchTab('transfer');
    expect(component.activeTab()).toBe('deposit');

    queryParams$.next(convertToParamMap({ tab: 'transfer' }));
    fixture.detectChanges();
    expect(component.activeTab()).toBe('deposit');
  });

  it('defaults ROLE_MERCHANT-only callers to transfer tab and hides deposit tab', () => {
    const { fixture, component, queryParams$ } = setupComponent(['ROLE_MERCHANT'], 'deposit');

    expect(component.canTransfer()).toBe(true);
    expect(component.canDeposit()).toBe(false);
    expect(component.activeTab()).toBe('transfer');

    const tabsText = fixture.nativeElement.querySelector('.tab-bar')?.textContent ?? '';
    expect(tabsText).toContain('Send P2P Transfer');
    expect(tabsText).not.toContain('Simulated Top-Up');

    component.switchTab('deposit');
    expect(component.activeTab()).toBe('transfer');

    queryParams$.next(convertToParamMap({ tab: 'deposit' }));
    fixture.detectChanges();
    expect(component.activeTab()).toBe('transfer');
  });

  it('marks both deposit and transfer descriptions invalid when exceeding 500 characters', () => {
    const { component } = setupComponent(['ROLE_USER']);
    const tooLong = 'x'.repeat(501);

    component.depositForm.controls.description.setValue(tooLong);
    component.transferForm.controls.description.setValue(tooLong);

    expect(component.depositForm.controls.description.valid).toBe(false);
    expect(component.transferForm.controls.description.valid).toBe(false);

    component.depositForm.controls.description.setValue('x'.repeat(500));
    component.transferForm.controls.description.setValue('x'.repeat(500));

    expect(component.depositForm.controls.description.valid).toBe(true);
    expect(component.transferForm.controls.description.valid).toBe(true);
  });
});
