import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { PagedResponse } from '../wallet/models/wallet.models';
import {
  WebhookCreatedResponse,
  WebhookDeliveryResponse,
  WebhookPingResponse,
} from './models/merchant.models';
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

const DELIVERY: WebhookDeliveryResponse = {
  id: 'del-1',
  outboxEventId: 'evt-1',
  webhookEndpointId: 'wh-1',
  endpointUrl: 'https://merchant.example/webhook',
  eventType: 'PAYMENT_SUCCEEDED',
  attemptNumber: 1,
  httpStatus: 200,
  responseSnippet: 'ok',
  deliveryStatus: 'DELIVERED',
  outboxStatus: 'PUBLISHED',
  nextAttemptAt: null,
  maskedSignature: 'X-PayFlow-Signature: t=1700000000,v1=••••',
  deliveredAt: '2027-01-02T12:01:00Z',
};

const EMPTY_DELIVERIES: PagedResponse<WebhookDeliveryResponse> = {
  content: [DELIVERY],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
  first: true,
  last: true,
  hasNext: false,
  hasPrevious: false,
};

const PING_RES: WebhookPingResponse = {
  eventId: 'evt-ping-1',
  webhookEndpointId: 'wh-1',
  eventType: 'WEBHOOK_TEST_PING',
  queuedAt: '2027-01-02T12:05:00Z',
};

describe('WebhooksComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('rejects non-HTTPS URLs, renders delivery logs, supports test ping, and wipes secret', () => {
    const registerWebhook = vi.fn(() => of(CREATED));
    const listWebhookDeliveries = vi.fn(() => of(EMPTY_DELIVERIES));
    const pingWebhook = vi.fn(() => of(PING_RES));

    TestBed.configureTestingModule({
      imports: [WebhooksComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: {
            listWebhooks: vi.fn(() => of([])),
            registerWebhook,
            listWebhookDeliveries,
            pingWebhook,
          },
        },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(WebhooksComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('DELIVERED');
    expect(fixture.nativeElement.textContent).toContain('X-PayFlow-Signature: t=1700000000,v1=••••');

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

    comp.sendPing('wh-1');
    expect(pingWebhook).toHaveBeenCalledWith('wh-1');
  });

  it('filters delivery logs by webhookId and displays RETRY nextAttemptAt and responseSnippet', () => {
    const retryDelivery: WebhookDeliveryResponse = {
      ...DELIVERY,
      id: 'del-retry-1',
      deliveryStatus: 'RETRY',
      outboxStatus: 'PENDING',
      httpStatus: 503,
      attemptNumber: 2,
      nextAttemptAt: '2027-01-02T12:10:00Z',
      responseSnippet: 'upstream timeout',
    };
    const listWebhookDeliveries = vi.fn(() =>
      of({ ...EMPTY_DELIVERIES, content: [retryDelivery] })
    );

    TestBed.configureTestingModule({
      imports: [WebhooksComponent],
      providers: [
        {
          provide: MerchantService,
          useValue: {
            listWebhooks: vi.fn(() =>
              of([
                {
                  id: 'wh-1',
                  url: 'https://merchant.example/webhook',
                  events: ['PAYMENT_SUCCEEDED'],
                  status: 'ACTIVE',
                  createdAt: '2027-01-02T12:00:00Z',
                },
              ])
            ),
            registerWebhook: vi.fn(),
            listWebhookDeliveries,
            pingWebhook: vi.fn(),
          },
        },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(WebhooksComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Next retry: 2027-01-02T12:10:00Z');
    expect(fixture.nativeElement.textContent).toContain('upstream timeout');

    comp.webhookIdFilter = 'wh-1';
    comp.loadDeliveries(0);

    expect(listWebhookDeliveries).toHaveBeenLastCalledWith({
      webhookId: 'wh-1',
      status: undefined,
      page: 0,
      size: 20,
    });
  });
});
