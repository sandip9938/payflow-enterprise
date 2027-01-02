import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { KycProfile } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { ToastService } from '../../core/ui/toast.service';
import { KycPageComponent } from './kyc-page.component';

const INITIAL_KYC: KycProfile = {
  id: null,
  userId: 'user-1',
  tier: 'TIER_0',
  status: null,
  documentType: null,
  documentLast4: null,
  verifiedAt: null,
  rejectionReason: null,
  limits: { maxSingleTransaction: 1000, maxDailyTransfer: 2000, maxSingleDeposit: 5000 },
};

describe('KycPageComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('enforces exactly 4 alphanumeric characters and transitions to PENDING on submit', () => {
    TestBed.configureTestingModule({
      imports: [KycPageComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { loadMyKyc: vi.fn(() => of(INITIAL_KYC)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });
    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(KycPageComponent);
    fixture.detectChanges();

    const comp = fixture.componentInstance;
    comp.form.controls.documentLast4.setValue('123');
    expect(comp.form.invalid).toBe(true);
    comp.form.controls.documentLast4.setValue('12345');
    expect(comp.form.invalid).toBe(true);
    comp.form.controls.documentLast4.setValue('12-4');
    expect(comp.form.invalid).toBe(true);

    comp.form.controls.documentType.setValue('NATIONAL_ID');
    comp.form.controls.documentLast4.setValue('ab12');
    expect(comp.form.valid).toBe(true);

    comp.submit();
    const req = httpMock.expectOne('/api/v1/kyc/submissions');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ documentType: 'NATIONAL_ID', documentNumber: 'AB12' });
    req.flush({ ...INITIAL_KYC, id: 'kyc-1', status: 'PENDING', documentType: 'NATIONAL_ID', documentLast4: 'AB12' });
    fixture.detectChanges();

    expect(comp.profile()?.status).toBe('PENDING');
    expect(fixture.nativeElement.textContent).toContain('PENDING');
    httpMock.verify();
  });

  it('surfaces 409 Conflict cleanly when a pending KYC submission already exists', () => {
    TestBed.configureTestingModule({
      imports: [KycPageComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { loadMyKyc: vi.fn(() => of(INITIAL_KYC)) } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });
    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(KycPageComponent);
    fixture.detectChanges();

    const comp = fixture.componentInstance;
    comp.form.controls.documentLast4.setValue('4567');
    comp.submit();

    httpMock
      .expectOne('/api/v1/kyc/submissions')
      .flush(
        { detail: 'Pending KYC submission already exists.' },
        { status: 409, statusText: 'Conflict' }
      );
    fixture.detectChanges();

    expect(comp.conflictError()).toBe('Pending KYC submission already exists.');
    expect(fixture.nativeElement.textContent).toContain('409 CONFLICT');
    httpMock.verify();
  });
});
