import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { ApiKeysComponent } from './api-keys.component';
import { ApiKeyIssuedResponse, ApiKeySummaryResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';

const ISSUED: ApiKeyIssuedResponse = {
  id: 'key-1',
  keyPrefix: 'pf_test_abcd1234',
  apiKey: 'pf_test_abcd1234_SUPER_SECRET_RAW_KEY',
  label: 'Checkout Prod',
  status: 'ACTIVE',
  expiresAt: null,
  createdAt: '2027-01-02T12:00:00Z',
};

const SUMMARY: ApiKeySummaryResponse = {
  id: 'key-1',
  keyPrefix: 'pf_test_abcd1234',
  label: 'Checkout Prod',
  status: 'ACTIVE',
  lastUsedAt: null,
  expiresAt: null,
  createdAt: '2027-01-02T12:00:00Z',
};

describe('ApiKeysComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('shows one-time plaintext API key inside modal and wipes secret from state on close', () => {
    const issueApiKey = vi.fn(() => of(ISSUED));
    TestBed.configureTestingModule({
      imports: [ApiKeysComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: { listApiKeys: vi.fn(() => of([])), issueApiKey, revokeApiKey: vi.fn() },
        },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(ApiKeysComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    comp.form.controls.label.setValue('Checkout Prod');
    comp.issue();
    fixture.detectChanges();

    expect(comp.issuedSecret()).toBe('pf_test_abcd1234_SUPER_SECRET_RAW_KEY');
    const dialog = fixture.nativeElement.querySelector('[role="dialog"]') as HTMLElement;
    expect(dialog).not.toBeNull();
    expect(dialog.textContent).toContain('pf_test_abcd1234_SUPER_SECRET_RAW_KEY');

    // Dismiss modal -> plaintext wiped immediately
    const saveBtn = Array.from(dialog.querySelectorAll('button')).find((b) =>
      (b as HTMLButtonElement).textContent?.includes('I Have Saved This Secret')
    ) as HTMLButtonElement;
    saveBtn.click();
    fixture.detectChanges();

    expect(comp.issuedSecret()).toBeNull();
    expect(comp.issuedPrefix()).toBeNull();
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('SUPER_SECRET_RAW_KEY');
    expect(fixture.nativeElement.textContent).toContain('pf_test_abcd1234');
  });

  it('revokes an active API key after confirmation and updates status to REVOKED', () => {
    const revokeApiKey = vi.fn(() => of(undefined));
    TestBed.configureTestingModule({
      imports: [ApiKeysComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: { listApiKeys: vi.fn(() => of([SUMMARY])), issueApiKey: vi.fn(), revokeApiKey },
        },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(ApiKeysComponent);
    fixture.detectChanges();

    const revokeBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Revoke'
    ) as HTMLButtonElement;
    revokeBtn.click();
    fixture.detectChanges();

    const confirmBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Confirm Revoke'
    ) as HTMLButtonElement;
    confirmBtn.click();
    fixture.detectChanges();

    expect(revokeApiKey).toHaveBeenCalledWith('key-1');
    expect(fixture.componentInstance.keys()[0].status).toBe('REVOKED');
    expect(fixture.nativeElement.textContent).toContain('REVOKED');
  });

  it('validates expiresAt must be in the future and forwards UTC ISO value', () => {
    const issueApiKey = vi.fn(() => of({ ...ISSUED, expiresAt: '2030-01-01T12:00:00Z' }));
    TestBed.configureTestingModule({
      imports: [ApiKeysComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: { listApiKeys: vi.fn(() => of([])), issueApiKey, revokeApiKey: vi.fn() },
        },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(ApiKeysComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    comp.form.controls.label.setValue('Expiring Key');
    comp.form.controls.expiresAt.setValue('2020-01-01T00:00');
    comp.form.controls.expiresAt.markAsDirty();
    fixture.detectChanges();
    expect(comp.form.controls.expiresAt.invalid).toBe(true);
    expect(fixture.nativeElement.textContent).toContain('Expiry must be in the future.');

    comp.form.controls.expiresAt.setValue('2030-01-01T12:00');
    expect(comp.form.valid).toBe(true);

    comp.issue();
    expect(issueApiKey).toHaveBeenCalledWith({
      label: 'Expiring Key',
      expiresAt: '2030-01-01T12:00:00Z',
    });
  });
});
