import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { PaymentSummary } from '../wallet/models/wallet.models';
import { RefundResponse } from './models/merchant.models';
import { RefundModalComponent } from './refund-modal.component';
import { MerchantService } from './services/merchant.service';

const MOCK_PAYMENT: PaymentSummary = {
  id: 'pay-100',
  externalRef: 'EXT-MRC-100',
  paymentType: 'MERCHANT_PAYMENT',
  sourceAccountId: 'acct-cust',
  destinationAccountId: 'acct-mrc',
  merchantId: 'mrc-1',
  journalId: 'jrn-100',
  originalPaymentId: null,
  amount: '100.0000',
  feeAmount: '1.5000',
  currency: 'INR',
  status: 'SUCCEEDED',
  failureReason: null,
  initiatedBy: 'mrc-1',
  createdAt: '2027-01-02T10:00:00Z',
  updatedAt: '2027-01-02T10:00:00Z',
};

const MOCK_REFUND: RefundResponse = {
  id: 'ref-1',
  externalRef: 'EXT-REF-1',
  paymentType: 'REFUND',
  originalPaymentId: 'pay-100',
  originalPaymentStatus: 'PARTIALLY_REFUNDED',
  sourceAccountId: 'acct-mrc',
  destinationAccountId: 'acct-cust',
  journalId: 'jrn-ref-1',
  originalJournalId: 'jrn-100',
  amount: '40.0000',
  totalRefunded: '40.0000',
  remainingRefundable: '60.0000',
  currency: 'INR',
  status: 'SUCCEEDED',
  createdAt: '2027-01-02T11:00:00Z',
};

describe('RefundModalComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('blocks over-refunds client-side and sends UUID Idempotency-Key on valid partial refund', () => {
    const refundPayment = vi.fn(() => of(MOCK_REFUND));
    TestBed.configureTestingModule({
      imports: [RefundModalComponent],
      providers: [
        { provide: MerchantService, useValue: { refundPayment } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(RefundModalComponent);
    const component = fixture.componentInstance;
    const emitted: RefundResponse[] = [];
    component.refunded.subscribe((r) => emitted.push(r));
    fixture.componentRef.setInput('payment', MOCK_PAYMENT);
    fixture.componentRef.setInput('remainingRefundable', 100);
    fixture.detectChanges();

    // Over-refund rejected before HTTP call
    component.amountInput.set('120.00');
    component.submit();
    fixture.detectChanges();
    expect(refundPayment).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('exceeds remaining refundable balance');

    // Valid partial refund
    component.amountInput.set('40.00');
    component.reasonInput.set('Damaged box');
    component.submit();
    expect(refundPayment).toHaveBeenCalledWith(
      'pay-100',
      { amount: 40, reason: 'Damaged box' },
      expect.stringMatching(/^[0-9a-f-]{36}$/i)
    );
    expect(emitted).toEqual([MOCK_REFUND]);
  });

  it('displays RFC 7807 422 error cleanly on over-refund server response', () => {
    const err422 = new HttpErrorResponse({
      status: 422,
      error: {
        errorCode: 'REFUND_AMOUNT_EXCEEDS_REMAINDER',
        detail: 'Refund amount exceeds remaining refundable balance.',
      },
    });
    TestBed.configureTestingModule({
      imports: [RefundModalComponent],
      providers: [
        { provide: MerchantService, useValue: { refundPayment: vi.fn(() => throwError(() => err422)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(RefundModalComponent);
    fixture.componentRef.setInput('payment', MOCK_PAYMENT);
    fixture.componentRef.setInput('remainingRefundable', 100);
    fixture.detectChanges();

    fixture.componentInstance.amountInput.set('50.00');
    fixture.componentInstance.submit();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('422 REFUND_AMOUNT_EXCEEDS_REMAINDER');
    expect(fixture.nativeElement.textContent).toContain('Refund amount exceeds remaining refundable balance.');
  });

  it('warns on payload modification after failed attempt and clears error on Regenerate', () => {
    const err422 = new HttpErrorResponse({
      status: 422,
      error: { errorCode: 'REFUND_REJECTED', detail: 'Rejected.' },
    });
    TestBed.configureTestingModule({
      imports: [RefundModalComponent],
      providers: [
        { provide: MerchantService, useValue: { refundPayment: vi.fn(() => throwError(() => err422)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(RefundModalComponent);
    const comp = fixture.componentInstance;
    fixture.componentRef.setInput('payment', MOCK_PAYMENT);
    fixture.componentRef.setInput('remainingRefundable', 100);
    fixture.detectChanges();

    const firstKey = comp.idemKey.key();
    comp.amountInput.set('50.00');
    comp.submit();
    fixture.detectChanges();
    expect(comp.serverError()).toBe('Rejected.');
    expect(comp.payloadChanged()).toBe(false);

    // Edit amount -> payloadChanged turns true and warning shows
    comp.amountInput.set('30.00');
    fixture.detectChanges();
    expect(comp.payloadChanged()).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('409 IDEMPOTENCY_KEY_REUSED');

    const regenBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Regenerate'
    ) as HTMLButtonElement;
    regenBtn.click();
    fixture.detectChanges();

    expect(comp.idemKey.key()).not.toBe(firstKey);
    expect(comp.serverError()).toBeNull();
    expect(comp.payloadChanged()).toBe(false);
  });
});
