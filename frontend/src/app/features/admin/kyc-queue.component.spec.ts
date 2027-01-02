import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { PagedResponse } from '../wallet/models/wallet.models';
import { KycQueueComponent } from './kyc-queue.component';
import { AdminKycProfileResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';

const ROW_A = '11111111-1111-4111-8111-111111111111';
const ROW_B = '22222222-2222-4222-8222-222222222222';

function makeResponse(id: string, overrides: Partial<AdminKycProfileResponse> = {}): AdminKycProfileResponse {
  return {
    id,
    userId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
    tier: 'TIER_0',
    status: 'PENDING',
    documentType: 'PASSPORT',
    documentLast4: '4567',
    verifiedBy: null,
    verifiedAt: null,
    rejectionReason: null,
    createdAt: '2027-01-01T00:00:00Z',
    updatedAt: '2027-01-02T11:00:00Z',
    limits: { maxSingleTransaction: 1000, maxDailyTransfer: 2000, maxSingleDeposit: 5000 },
    ...overrides,
  };
}

function pageOf(content: AdminKycProfileResponse[]): PagedResponse<AdminKycProfileResponse> {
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

describe('KycQueueComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('requires a non-empty rejection reason in modal before calling decideKyc', () => {
    const adminMock = {
      listKycProfiles: vi.fn(() => of(pageOf([makeResponse(ROW_A)]))),
      decideKyc: vi.fn(() =>
        of(makeResponse(ROW_A, { status: 'REJECTED', tier: 'TIER_0', rejectionReason: 'Blurry scan' }))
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
    fixture.detectChanges();

    const component = fixture.componentInstance;
    component.openRejectModal(ROW_A);
    fixture.detectChanges();

    const confirmBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Confirm Reject'
    ) as HTMLButtonElement;
    expect(confirmBtn.disabled).toBe(true);

    component.rejectReason.set('   ');
    fixture.detectChanges();
    expect(confirmBtn.disabled).toBe(true);
    component.confirmReject();
    expect(adminMock.decideKyc).not.toHaveBeenCalled();

    component.rejectReason.set('  Blurry scan  ');
    fixture.detectChanges();
    expect(confirmBtn.disabled).toBe(false);
    confirmBtn.click();
    fixture.detectChanges();

    expect(adminMock.decideKyc).toHaveBeenCalledWith(ROW_A, {
      decision: 'REJECTED',
      rejectionReason: 'Blurry scan',
    });
    expect(component.items()[0].status).toBe('REJECTED');
  });

  it('preserves independent approval tier per queued row', () => {
    const adminMock = {
      listKycProfiles: vi.fn(() => of(pageOf([makeResponse(ROW_A), makeResponse(ROW_B)]))),
      decideKyc: vi.fn((id: string, body: { tier?: string }) =>
        of(makeResponse(id, { status: 'APPROVED', tier: (body.tier as 'TIER_1' | 'TIER_2') ?? 'TIER_1' }))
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
    fixture.detectChanges();

    const comp = fixture.componentInstance;
    comp.setTierFor(ROW_A, 'TIER_1');
    comp.setTierFor(ROW_B, 'TIER_2');
    fixture.detectChanges();

    comp.approve(ROW_A);
    expect(adminMock.decideKyc).toHaveBeenCalledWith(ROW_A, {
      decision: 'APPROVED',
      tier: 'TIER_1',
    });
  });
});
