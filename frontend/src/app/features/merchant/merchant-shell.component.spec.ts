import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '../../core/auth/auth.service';
import { ToastService } from '../../core/ui/toast.service';
import { AccountSummary, PagedResponse } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { MerchantShellComponent } from './merchant-shell.component';
import { MerchantResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';

const MOCK_MERCHANT: MerchantResponse = {
  id: 'mrc-1',
  ownerUserId: 'user-1',
  businessName: 'PayFlow Coffee',
  businessCategory: 'FOOD',
  feeBps: 150,
  defaultCurrency: 'INR',
  walletAccountId: 'acct-mrc',
  status: 'ACTIVE',
  createdAt: '2027-01-02T09:00:00Z',
};

const MOCK_WALLET: AccountSummary = {
  id: 'acct-mrc',
  accountNumber: 'PFW-MRC-0001',
  ownerUserId: 'user-1',
  merchantId: 'mrc-1',
  accountType: 'MERCHANT',
  currency: 'INR',
  balance: '246.2500',
  status: 'ACTIVE',
  version: 1,
  createdAt: '2027-01-02T09:00:00Z',
};

const EMPTY_PAGE: PagedResponse<never> = {
  content: [],
  page: 0,
  size: 20,
  totalElements: 0,
  totalPages: 0,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('MerchantShellComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('shows onboarding for non-merchants (404) and refreshes JWT roles after onboarding', () => {
    const refresh = vi.fn(() => of({} as never));
    const listAccounts = vi.fn(() => of([MOCK_WALLET]));
    TestBed.configureTestingModule({
      imports: [MerchantShellComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: {
            getMyMerchant: vi.fn(() => throwError(() => new HttpErrorResponse({ status: 404 }))),
            onboardMerchant: vi.fn(() => of(MOCK_MERCHANT)),
          },
        },
        { provide: AuthService, useValue: { refresh, loadMe: vi.fn(() => of({})) } },
        { provide: WalletService, useValue: { listAccounts, listPayments: vi.fn(() => of(EMPTY_PAGE)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(MerchantShellComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Launch your PayFlow Merchant Account');

    fixture.componentInstance.handleOnboarded(MOCK_MERCHANT);
    fixture.detectChanges();

    expect(refresh).toHaveBeenCalled();
    expect(listAccounts).toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('PayFlow Coffee');
    expect(fixture.nativeElement.textContent).toContain('150 bps = 1.50%');
    expect(fixture.nativeElement.textContent).toContain('246.2500');
  });

  it('shows Retry error card instead of onboarding modal on 500 error and reloads cleanly', () => {
    const getMyMerchant = vi
      .fn()
      .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })))
      .mockReturnValueOnce(of(MOCK_MERCHANT));

    TestBed.configureTestingModule({
      imports: [MerchantShellComponent],
      providers: [
        { provide: MerchantService, useValue: { getMyMerchant } },
        { provide: AuthService, useValue: { refresh: vi.fn(), loadMe: vi.fn() } },
        { provide: WalletService, useValue: { listAccounts: vi.fn(() => of([MOCK_WALLET])), listPayments: vi.fn(() => of(EMPTY_PAGE)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(MerchantShellComponent);
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Unable to load merchant profile');
    expect(text).not.toContain('Launch your PayFlow Merchant Account');

    const retryBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Retry'
    ) as HTMLButtonElement;
    expect(retryBtn).toBeDefined();
    retryBtn.click();
    fixture.detectChanges();

    expect(getMyMerchant).toHaveBeenCalledTimes(2);
    expect(fixture.nativeElement.textContent).toContain('PayFlow Coffee');
  });
});
