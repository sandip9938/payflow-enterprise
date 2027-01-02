import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { PagedResponse } from '../wallet/models/wallet.models';
import { SettlementResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';
import { SettlementQueueComponent } from './settlement-queue.component';

const SETTLEMENT_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

const MOCK_REQUESTED: SettlementResponse = {
  id: SETTLEMENT_ID,
  merchantId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  sourceAccountId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  journalId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
  amount: '250.0000',
  currency: 'INR',
  bankReference: null,
  status: 'REQUESTED',
  reviewedBy: null,
  createdAt: '2027-01-02T10:00:00Z',
  updatedAt: '2027-01-02T10:00:00Z',
};

const PAGE: PagedResponse<SettlementResponse> = {
  content: [MOCK_REQUESTED],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

describe('SettlementQueueComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('loads live settlements and requires confirmation modal before REJECTED reversal', () => {
    const listSettlements = vi.fn(() => of(PAGE));
    const decideSettlement = vi.fn(() =>
      of({ ...MOCK_REQUESTED, status: 'REJECTED' as const })
    );

    TestBed.configureTestingModule({
      imports: [SettlementQueueComponent],
      providers: [
        { provide: AdminService, useValue: { listSettlements, decideSettlement } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(SettlementQueueComponent);
    fixture.componentRef.setInput('isAdmin', true);
    fixture.detectChanges();

    expect(listSettlements).toHaveBeenCalledWith({ status: 'REQUESTED', page: 0, size: 20 });
    expect(fixture.nativeElement.textContent).toContain(SETTLEMENT_ID);

    const rejectBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (btn) => (btn as HTMLButtonElement).textContent?.trim() === 'Reject'
    ) as HTMLButtonElement;
    rejectBtn.click();
    fixture.detectChanges();

    expect(decideSettlement).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('REVERSAL');

    const confirmBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (btn) => (btn as HTMLButtonElement).textContent?.trim() === 'Confirm Reject & Reverse'
    ) as HTMLButtonElement;
    confirmBtn.click();
    fixture.detectChanges();

    expect(decideSettlement).toHaveBeenCalledWith(SETTLEMENT_ID, { decision: 'REJECTED' });
    expect(fixture.componentInstance.items()[0].status).toBe('REJECTED');
  });
});
