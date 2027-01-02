import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { KycQueueComponent } from './kyc-queue.component';
import { AdminKycProfileResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';

const KYC_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

function makeResponse(overrides: Partial<AdminKycProfileResponse>): AdminKycProfileResponse {
  return {
    id: KYC_ID,
    userId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
    tier: 'TIER_1',
    status: 'APPROVED',
    documentType: 'PASSPORT',
    documentLast4: '4567',
    verifiedBy: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
    verifiedAt: '2027-01-02T11:00:00Z',
    rejectionReason: null,
    createdAt: '2027-01-01T00:00:00Z',
    updatedAt: '2027-01-02T11:00:00Z',
    limits: { maxSingleTransaction: 10000, maxDailyTransfer: 50000, maxSingleDeposit: 50000 },
    ...overrides,
  };
}

describe('KycQueueComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('requires a non-empty rejection reason in modal before calling decideKyc', () => {
    const adminMock = {
      decideKyc: vi.fn(() =>
        of(makeResponse({ status: 'REJECTED', tier: 'TIER_0', rejectionReason: 'Blurry scan' }))
      ),
    };

    TestBed.configureTestingModule({
      imports: [KycQueueComponent],
      providers: [
        { provide: AdminService, useValue: adminMock },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(KycQueueComponent);
    fixture.componentRef.setInput('isAdmin', true);
    const component = fixture.componentInstance;
    component.newProfileId = KYC_ID;
    component.addSubmission();
    fixture.detectChanges();

    component.openRejectModal(KYC_ID);
    fixture.detectChanges();

    const confirmBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Confirm Reject'
    ) as HTMLButtonElement;
    expect(confirmBtn.disabled).toBe(true);

    // Whitespace-only reason remains invalid
    component.rejectReason.set('   ');
    fixture.detectChanges();
    expect(confirmBtn.disabled).toBe(true);
    component.confirmReject();
    expect(adminMock.decideKyc).not.toHaveBeenCalled();

    // Non-empty reason enables confirm and sends trimmed payload
    component.rejectReason.set('  Blurry scan  ');
    fixture.detectChanges();
    expect(confirmBtn.disabled).toBe(false);
    confirmBtn.click();
    fixture.detectChanges();

    expect(adminMock.decideKyc).toHaveBeenCalledWith(KYC_ID, {
      decision: 'REJECTED',
      rejectionReason: 'Blurry scan',
    });
    expect(component.items()[0].status).toBe('REJECTED');
    expect(component.items()[0].documentLast4).toBe('4567');
  });

  it('approves KYC submission with selected tier', () => {
    const adminMock = {
      decideKyc: vi.fn(() => of(makeResponse({ status: 'APPROVED', tier: 'TIER_2' }))),
    };

    TestBed.configureTestingModule({
      imports: [KycQueueComponent],
      providers: [
        { provide: AdminService, useValue: adminMock },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(KycQueueComponent);
    fixture.componentRef.setInput('isAdmin', true);
    const component = fixture.componentInstance;
    component.newProfileId = KYC_ID;
    component.selectedTier = 'TIER_2';
    component.addSubmission();
    component.approve(KYC_ID, 'TIER_2');
    fixture.detectChanges();

    expect(adminMock.decideKyc).toHaveBeenCalledWith(KYC_ID, {
      decision: 'APPROVED',
      tier: 'TIER_2',
    });
    expect(component.items()[0].tier).toBe('TIER_2');
  });

  it('preserves each queued row approval tier when dropdown selection changes', () => {
    const rowA = '11111111-1111-4111-8111-111111111111';
    const rowB = '22222222-2222-4222-8222-222222222222';
    const adminMock = {
      decideKyc: vi.fn((id: string, body: { tier?: string }) =>
        of(makeResponse({ id, status: 'APPROVED', tier: (body.tier as 'TIER_1' | 'TIER_2') ?? 'TIER_1' }))
      ),
    };

    TestBed.configureTestingModule({
      imports: [KycQueueComponent],
      providers: [
        { provide: AdminService, useValue: adminMock },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(KycQueueComponent);
    fixture.componentRef.setInput('isAdmin', true);
    const component = fixture.componentInstance;

    component.selectedTier = 'TIER_1';
    component.newProfileId = rowA;
    component.addSubmission();

    component.selectedTier = 'TIER_2';
    component.newProfileId = rowB;
    component.addSubmission();
    fixture.detectChanges();

    // Find Approve button inside rowA's table row and click it
    const rows = Array.from(fixture.nativeElement.querySelectorAll('tbody tr')) as HTMLTableRowElement[];
    const trA = rows.find((r) => r.textContent?.includes(rowA))!;
    expect(trA.textContent).toContain('Approve (TIER_1)');
    const approveBtnA = trA.querySelector('button.btn-primary') as HTMLButtonElement;
    approveBtnA.click();
    fixture.detectChanges();

    expect(adminMock.decideKyc).toHaveBeenCalledWith(rowA, {
      decision: 'APPROVED',
      tier: 'TIER_1',
    });
  });
});
