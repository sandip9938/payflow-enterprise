import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { WalletService } from './wallet.service';

describe('WalletService', () => {
  let service: WalletService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(WalletService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('attaches Idempotency-Key header on deposit and transfer calls', () => {
    service
      .deposit({ accountId: 'acc-1', amount: 500, currency: 'INR' }, 'idem-dep-123')
      .subscribe();
    const depReq = httpMock.expectOne('/api/v1/payments/deposits');
    expect(depReq.request.method).toBe('POST');
    expect(depReq.request.headers.get('Idempotency-Key')).toBe('idem-dep-123');
    depReq.flush({ status: 'SUCCEEDED', newBalance: 500 });

    service
      .transfer(
        { sourceAccountId: 'acc-1', destinationAccountId: 'acc-2', amount: 100, currency: 'INR' },
        'idem-trf-456'
      )
      .subscribe();
    const trfReq = httpMock.expectOne('/api/v1/transfers');
    expect(trfReq.request.method).toBe('POST');
    expect(trfReq.request.headers.get('Idempotency-Key')).toBe('idem-trf-456');
    trfReq.flush({ status: 'SUCCEEDED', newSourceBalance: 400 });
  });

  it('passes filter query params when fetching account ledger', () => {
    service.getAccountLedger('acc-1', { direction: 'CREDIT', page: 0, size: 50 }).subscribe();
    const req = httpMock.expectOne(
      '/api/v1/accounts/acc-1/ledger?direction=CREDIT&page=0&size=50'
    );
    expect(req.request.method).toBe('GET');
    req.flush({ content: [], page: 0, size: 50, totalElements: 0, totalPages: 0, first: true, last: true, hasNext: false, hasPrevious: false });
  });
});
