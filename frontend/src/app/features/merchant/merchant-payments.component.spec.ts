import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PagedResponse, PaymentSummary } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { MerchantPaymentsComponent } from './merchant-payments.component';
import { MerchantService } from './services/merchant.service';

function makePayment(id: string, overrides: Partial<PaymentSummary> = {}): PaymentSummary {
  return {
    id,
    externalRef: `EXT-${id}`,
    paymentType: 'MERCHANT_PAYMENT',
    sourceAccountId: 'acct-cust',
    destinationAccountId: 'acct-mrc',
    merchantId: 'mrc-1',
    journalId: `jrn-${id}`,
    originalPaymentId: null,
    amount: '100.0000',
    feeAmount: '1.5000',
    currency: 'INR',
    status: 'PARTIALLY_REFUNDED',
    failureReason: null,
    initiatedBy: 'mrc-1',
    createdAt: '2027-01-02T10:00:00Z',
    updatedAt: '2027-01-02T10:00:00Z',
    ...overrides,
  };
}

function pageOf(content: PaymentSummary[]): PagedResponse<PaymentSummary> {
  return {
    content,
    page: 0,
    size: 20,
    totalElements: content.length,
    totalPages: 1,
    first: true,
    last: true,
    hasNext: false,
    hasPrevious: false,
  };
}

describe('MerchantPaymentsComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('hydrates remaining refundable counting only INITIATED/PENDING/PROCESSING/SUCCEEDED refunds', () => {
    const merchantPayment = makePayment('pay-1', { amount: '100.0000', status: 'PARTIALLY_REFUNDED' });
    const refunds: PaymentSummary[] = [
      makePayment('r1', { paymentType: 'REFUND', originalPaymentId: 'pay-1', amount: '20.0000', status: 'SUCCEEDED' }),
      makePayment('r2', { paymentType: 'REFUND', originalPaymentId: 'pay-1', amount: '15.0000', status: 'PROCESSING' }),
      makePayment('r3', { paymentType: 'REFUND', originalPaymentId: 'pay-1', amount: '50.0000', status: 'FAILED' }),
      makePayment('r4', { paymentType: 'REFUND', originalPaymentId: 'pay-1', amount: '40.0000', status: 'REVERSED' }),
    ];

    const listPayments = vi.fn((query: { paymentType?: string }) =>
      query.paymentType === 'REFUND' ? of(pageOf(refunds)) : of(pageOf([merchantPayment]))
    );

    TestBed.configureTestingModule({
      imports: [MerchantPaymentsComponent],
      providers: [
        { provide: WalletService, useValue: { listPayments } },
        { provide: MerchantService, useValue: { refundPayment: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(MerchantPaymentsComponent);
    const comp = fixture.componentInstance;
    comp.merchantWalletId = 'acct-mrc';
    comp.load(0);
    fixture.detectChanges();

    expect(comp.remainingFor(merchantPayment)).toBeCloseTo(65, 4);
  });
});
