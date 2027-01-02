import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { ReconciliationReport } from './models/admin.models';
import { ReconciliationCardComponent } from './reconciliation-card.component';
import { AdminService } from './services/admin.service';

describe('ReconciliationCardComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('renders HEALTHY status and exact currency debit/credit totals', () => {
    const report: ReconciliationReport = {
      status: 'HEALTHY',
      checkedAt: '2027-01-02T12:00:00Z',
      currenciesChecked: 1,
      journalsChecked: 12,
      accountsChecked: 5,
      currencySummaries: [
        { currency: 'INR', totalDebits: '2500.0000', totalCredits: '2500.0000', difference: '0.0000', balanced: true },
      ],
      discrepancies: [],
    };
    TestBed.configureTestingModule({
      imports: [ReconciliationCardComponent],
      providers: [
        { provide: AdminService, useValue: { runReconciliation: vi.fn(() => of(report)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(ReconciliationCardComponent);
    fixture.componentInstance.run();
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('HEALTHY');
    expect(text).toContain('2500.0000');
    expect(text).toContain('BALANCED');
  });

  it('surfaces DRIFT DETECTED and discrepancy details when imbalances exist', () => {
    const report: ReconciliationReport = {
      status: 'DISCREPANCIES_FOUND',
      checkedAt: '2027-01-02T12:05:00Z',
      currenciesChecked: 1,
      journalsChecked: 12,
      accountsChecked: 5,
      currencySummaries: [
        { currency: 'INR', totalDebits: '2500.0000', totalCredits: '2400.0000', difference: '100.0000', balanced: false },
      ],
      discrepancies: [
        {
          type: 'ACCOUNT_BALANCE_DRIFT',
          currency: 'INR',
          entityId: '11111111-1111-4111-8111-111111111111',
          referenceCode: 'PFW-DRIFT-1',
          expected: '500.0000',
          actual: '400.0000',
          difference: '100.0000',
          detail: 'Cached balance drifted from ledger entries',
        },
      ],
    };
    TestBed.configureTestingModule({
      imports: [ReconciliationCardComponent],
      providers: [
        { provide: AdminService, useValue: { runReconciliation: vi.fn(() => of(report)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(ReconciliationCardComponent);
    fixture.componentInstance.run();
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('DRIFT DETECTED');
    expect(text).toContain('ACCOUNT_BALANCE_DRIFT');
    expect(text).toContain('PFW-DRIFT-1');
    expect(text).toContain('Cached balance drifted from ledger entries');
  });
});
