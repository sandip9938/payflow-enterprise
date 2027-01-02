import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PagedResponse, PaymentSummary } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { PaymentsPageComponent } from './payments-page.component';

const MOCK_PAYMENT: PaymentSummary = {
  id: 'pay-1',
  externalRef: 'EXT-TRF-001',
  paymentType: 'P2P_TRANSFER',
  sourceAccountId: 'acct-src',
  destinationAccountId: 'acct-dst',
  merchantId: null,
  journalId: 'jrn-001',
  originalPaymentId: null,
  amount: '250.0000',
  feeAmount: '3.7500',
  currency: 'INR',
  status: 'SUCCEEDED',
  failureReason: null,
  initiatedBy: 'user-1',
  createdAt: '2027-01-02T10:00:00Z',
  updatedAt: '2027-01-02T10:00:01Z',
};

const PAGED: PagedResponse<PaymentSummary> = {
  content: [MOCK_PAYMENT],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('PaymentsPageComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('loads payments, filters by status, and opens lifecycle detail modal on row click', () => {
    const listPayments = vi.fn(() => of(PAGED));
    const getPayment = vi.fn(() => of(MOCK_PAYMENT));

    TestBed.configureTestingModule({
      imports: [PaymentsPageComponent],
      providers: [
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: { data: {} },
            queryParamMap: of(convertToParamMap({})),
          },
        },
        {
          provide: WalletService,
          useValue: { listPayments, getPayment, listAccounts: vi.fn(() => of([])) },
        },
      ],
    });

    const fixture = TestBed.createComponent(PaymentsPageComponent);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('EXT-TRF-001');
    const row = fixture.nativeElement.querySelector('tbody tr') as HTMLTableRowElement;
    row.click();
    fixture.detectChanges();

    expect(getPayment).toHaveBeenCalledWith('pay-1');
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('jrn-001');
    expect(fixture.nativeElement.textContent).toContain('PROCESSING');

    fixture.componentInstance.statusFilter = 'FAILED';
    fixture.componentInstance.loadPayments(0);
    expect(listPayments).toHaveBeenLastCalledWith(
      expect.objectContaining({ status: 'FAILED', page: 0, size: 20 })
    );
  });
});
