import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { SettlementResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';
import { SettlementQueueComponent } from './settlement-queue.component';

const SETTLEMENT_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

const MOCK_REJECTED: SettlementResponse = {
  id: SETTLEMENT_ID,
  merchantId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  sourceAccountId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  journalId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
  amount: '250.0000',
  currency: 'INR',
  bankReference: null,
  status: 'REJECTED',
  reviewedBy: 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee',
  createdAt: '2027-01-02T10:00:00Z',
  updatedAt: '2027-01-02T12:00:00Z',
};

describe('SettlementQueueComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('requires confirmation modal before executing REJECTED reversal decision', () => {
    const decideSettlement = vi.fn(() => of(MOCK_REJECTED));

    TestBed.configureTestingModule({
      imports: [SettlementQueueComponent],
      providers: [
        { provide: AdminService, useValue: { decideSettlement } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(SettlementQueueComponent);
    fixture.componentRef.setInput('isAdmin', true);
    const component = fixture.componentInstance;
    component.settlementId = SETTLEMENT_ID;
    fixture.detectChanges();

    const rejectBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (btn) => (btn as HTMLButtonElement).textContent?.trim() === 'Reject & Reverse to Wallet'
    ) as HTMLButtonElement;
    expect(rejectBtn).toBeDefined();
    rejectBtn.click();
    fixture.detectChanges();

    // Must NOT fire PATCH until explicitly confirmed
    expect(decideSettlement).not.toHaveBeenCalled();
    expect(component.confirmingRejectId()).toBe(SETTLEMENT_ID);
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).not.toBeNull();
    expect(fixture.nativeElement.textContent).toContain('REVERSAL');

    const confirmBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (btn) => (btn as HTMLButtonElement).textContent?.trim() === 'Confirm Reject & Reverse'
    ) as HTMLButtonElement;
    expect(confirmBtn).toBeDefined();
    confirmBtn.click();
    fixture.detectChanges();

    expect(decideSettlement).toHaveBeenCalledWith(SETTLEMENT_ID, { decision: 'REJECTED' });
    expect(component.confirmingRejectId()).toBeNull();
    expect(component.history()[0].status).toBe('REJECTED');
  });
});
