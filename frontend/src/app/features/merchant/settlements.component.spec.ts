import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { MerchantSettlementResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';
import { SettlementsComponent } from './settlements.component';

const MOCK_SETTLEMENT: MerchantSettlementResponse = {
  id: 'stl-1',
  merchantId: 'mrc-1',
  sourceAccountId: 'acct-mrc',
  journalId: 'jrn-stl-1',
  amount: '100.0000',
  currency: 'INR',
  bankReference: 'HDFC-123',
  status: 'REQUESTED',
  reviewedBy: null,
  createdAt: '2027-01-02T12:00:00Z',
  updatedAt: '2027-01-02T12:00:00Z',
};

describe('SettlementsComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('sends UUID Idempotency-Key on payout request and renders RFC 7807 422 on overdraft', () => {
    const requestSettlement = vi
      .fn()
      .mockReturnValueOnce(of(MOCK_SETTLEMENT))
      .mockReturnValueOnce(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 422,
              error: { errorCode: 'INSUFFICIENT_FUNDS', detail: 'Wallet balance is too low.' },
            })
        )
      );

    TestBed.configureTestingModule({
      imports: [SettlementsComponent],
      providers: [
        { provide: MerchantService, useValue: { listSettlements: vi.fn(() => of([])), requestSettlement } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(SettlementsComponent);
    const comp = fixture.componentInstance;
    const balanceSpy = vi.fn();
    comp.balanceChanged.subscribe(balanceSpy);
    fixture.detectChanges();

    comp.form.setValue({ amount: '100.00', bankReference: 'HDFC-123' });
    comp.submit();
    fixture.detectChanges();

    expect(requestSettlement).toHaveBeenCalledWith(
      { amount: 100, currency: 'INR', bankReference: 'HDFC-123' },
      expect.stringMatching(/^[0-9a-f-]{36}$/i)
    );
    expect(balanceSpy).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.textContent).toContain('REQUESTED');

    // Overdraft attempt surfaces RFC 7807 422 cleanly
    comp.form.setValue({ amount: '99999.00', bankReference: '' });
    comp.submit();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('422 INSUFFICIENT_FUNDS');
    expect(fixture.nativeElement.textContent).toContain('Wallet balance is too low.');
  });
});
