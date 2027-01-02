import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Data, ParamMap, convertToParamMap } from '@angular/router';
import { BehaviorSubject, Subject, of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PagedResponse, PaymentSummary } from '../wallet/models/wallet.models';
import { WalletService } from '../wallet/services/wallet.service';
import { PaymentsPageComponent } from './payments-page.component';

const SUCCEEDED_PAYMENT: PaymentSummary = {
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

const FAILED_PAYMENT: PaymentSummary = {
  ...SUCCEEDED_PAYMENT,
  id: 'pay-2',
  externalRef: 'EXT-TRF-002',
  journalId: null,
  status: 'FAILED',
  failureReason: 'INSUFFICIENT_FUNDS',
};

const PAGED: PagedResponse<PaymentSummary> = {
  content: [SUCCEEDED_PAYMENT, FAILED_PAYMENT],
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

function setup(
  getPaymentImpl: (id: string) => unknown = (id: string) =>
    of(id === 'pay-1' ? SUCCEEDED_PAYMENT : FAILED_PAYMENT),
  initialData: Data = {},
  initialParams: Record<string, string> = {}
) {
  const data$ = new BehaviorSubject<Data>(initialData);
  const queryParams$ = new BehaviorSubject<ParamMap>(convertToParamMap(initialParams));
  const listPayments = vi.fn(() => of(PAGED));
  const getPayment = vi.fn(getPaymentImpl as (id: string) => ReturnType<typeof of<PaymentSummary>>);

  TestBed.configureTestingModule({
    imports: [PaymentsPageComponent],
    providers: [
      {
        provide: ActivatedRoute,
        useValue: {
          data: data$.asObservable(),
          queryParamMap: queryParams$.asObservable(),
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
  return { fixture, component: fixture.componentInstance, listPayments, getPayment, data$, queryParams$ };
}

describe('PaymentsPageComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('renders reactive lifecycle state machine steps and updates when switching rows', () => {
    const { fixture, component, listPayments, getPayment } = setup();

    const rows = Array.from(fixture.nativeElement.querySelectorAll('tbody tr')) as HTMLTableRowElement[];
    expect(rows.length).toBe(2);

    // Open SUCCEEDED row
    rows[0].click();
    fixture.detectChanges();

    expect(getPayment).toHaveBeenCalledWith('pay-1');
    let dialog = fixture.nativeElement.querySelector('[role="dialog"]') as HTMLElement;
    expect(dialog).not.toBeNull();
    expect(dialog.querySelector('header .pill')?.classList.contains('pill-success')).toBe(true);
    let steps = Array.from(dialog.querySelectorAll('.state-track .step')) as HTMLElement[];
    expect(steps.map((s) => `${s.textContent?.trim()}:${s.getAttribute('data-state')}`)).toEqual([
      'INITIATED:done',
      'PENDING:done',
      'PROCESSING:done',
      'SUCCEEDED:done',
    ]);
    expect(dialog.textContent).toContain('jrn-001');

    // Close and open FAILED row
    component.closeDetail();
    fixture.detectChanges();
    rows[1].click();
    fixture.detectChanges();

    expect(getPayment).toHaveBeenCalledWith('pay-2');
    dialog = fixture.nativeElement.querySelector('[role="dialog"]') as HTMLElement;
    expect(dialog.querySelector('header .pill')?.classList.contains('pill-error')).toBe(true);
    steps = Array.from(dialog.querySelectorAll('.state-track .step')) as HTMLElement[];
    expect(steps.map((s) => `${s.textContent?.trim()}:${s.getAttribute('data-state')}`)).toEqual([
      'INITIATED:done',
      'PENDING:done',
      'PROCESSING:done',
      'FAILED:error',
    ]);
    expect(dialog.textContent).toContain('INSUFFICIENT_FUNDS');

    component.statusFilter = 'FAILED';
    component.loadPayments(0);
    expect(listPayments).toHaveBeenLastCalledWith(
      expect.objectContaining({ status: 'FAILED', page: 0, size: 20 })
    );
  });

  it('ignores stale getPayment responses after switching rows', () => {
    const pay1$ = new Subject<PaymentSummary>();
    const pay2$ = new Subject<PaymentSummary>();
    const { fixture, component } = setup((id) =>
      id === 'pay-1' ? pay1$.asObservable() : pay2$.asObservable()
    );

    component.openDetail(SUCCEEDED_PAYMENT);
    fixture.detectChanges();

    component.openDetail(FAILED_PAYMENT);
    fixture.detectChanges();

    // Stale response for pay-1 arrives AFTER pay-2 is selected
    pay1$.next({ ...SUCCEEDED_PAYMENT, externalRef: 'STALE-PAY-1' });
    fixture.detectChanges();

    expect(component.selectedPayment()?.id).toBe('pay-2');
    expect(component.selectedPayment()?.externalRef).toBe('EXT-TRF-002');
    expect(component.detailLoading()).toBe(true);

    // Current response for pay-2 arrives
    pay2$.next({ ...FAILED_PAYMENT, externalRef: 'FRESH-PAY-2' });
    fixture.detectChanges();

    expect(component.selectedPayment()?.externalRef).toBe('FRESH-PAY-2');
    expect(component.detailLoading()).toBe(false);
  });

  it('switches activeTab reactively when route data defaultTab changes', () => {
    const { fixture, component, data$ } = setup(undefined, { defaultTab: 'ledger' });
    expect(component.activeTab()).toBe('ledger');

    data$.next({});
    fixture.detectChanges();
    expect(component.activeTab()).toBe('payments');
  });
});
