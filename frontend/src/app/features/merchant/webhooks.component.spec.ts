import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { WebhookCreatedResponse } from './models/merchant.models';
import { MerchantService } from './services/merchant.service';
import { WebhooksComponent } from './webhooks.component';

const CREATED: WebhookCreatedResponse = {
  id: 'wh-1',
  url: 'https://merchant.example/webhook',
  signingSecret: 'whsec_ONE_TIME_SECRET',
  events: ['PAYMENT_SUCCEEDED', 'SETTLEMENT_PAID'],
  status: 'ACTIVE',
  createdAt: '2027-01-02T12:00:00Z',
};

describe('WebhooksComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('rejects non-HTTPS and invalid URLs and wipes signingSecret on modal close', () => {
    const registerWebhook = vi.fn(() => of(CREATED));
    TestBed.configureTestingModule({
      imports: [WebhooksComponent],
      providers: [
        { provide: MerchantService, useValue: { listWebhooks: vi.fn(() => of([])), registerWebhook } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(WebhooksComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    comp.form.controls.url.setValue('http://insecure.example/hook');
    expect(comp.form.invalid).toBe(true);
    comp.form.controls.url.setValue('not-a-url');
    expect(comp.form.invalid).toBe(true);

    comp.form.controls.url.setValue('https://merchant.example/webhook');
    expect(comp.form.valid).toBe(true);

    comp.register();
    fixture.detectChanges();

    expect(registerWebhook).toHaveBeenCalledWith({
      url: 'https://merchant.example/webhook',
      events: ['PAYMENT_SUCCEEDED', 'REFUND_SUCCEEDED'],
    });
    expect(comp.signingSecret()).toBe('whsec_ONE_TIME_SECRET');

    comp.clearSecret();
    fixture.detectChanges();
    expect(comp.signingSecret()).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('whsec_ONE_TIME_SECRET');
  });
});
