import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { OPENAPI_ENDPOINTS, OpenApiModalComponent } from './openapi-modal.component';

describe('OpenApiModalComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('lists endpoints with auth schemes, Idempotency-Key flags, and Swagger links', () => {
    TestBed.configureTestingModule({ imports: [OpenApiModalComponent] });
    const fixture = TestBed.createComponent(OpenApiModalComponent);
    fixture.componentRef.setInput('open', true);
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('/api/v1/admin/reconciliation/run');
    expect(text).toContain('/api/v1/merchant-payments');
    expect(text).toContain('X-API-Key');
    expect(text).toContain('Idempotency-Key');

    const links = Array.from(fixture.nativeElement.querySelectorAll('a.swagger-chip')) as HTMLAnchorElement[];
    expect(links.length).toBe(4);
    expect(links.some((a) => a.href.includes('8081/swagger-ui'))).toBe(true);

    fixture.componentInstance.query.set('reconciliation');
    fixture.detectChanges();
    expect(fixture.componentInstance.filtered().length).toBe(1);
    expect(fixture.componentInstance.filtered()[0].path).toBe('/api/v1/admin/reconciliation/run');
  });

  it('matches exact backend role annotations for /kyc/me and /refunds', () => {
    const kycMe = OPENAPI_ENDPOINTS.find((ep) => ep.path === '/api/v1/kyc/me');
    const refunds = OPENAPI_ENDPOINTS.find((ep) => ep.path === '/api/v1/payments/{paymentId}/refunds');
    expect(kycMe?.roles).toBe('USER, MERCHANT');
    expect(refunds?.roles).toBe('MERCHANT, ADMIN');
  });
});
