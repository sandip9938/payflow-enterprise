import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { beforeEach, describe, expect, it } from 'vitest';
import { AuthService } from '../../core/auth/auth.service';
import { LandingComponent } from './landing.component';

function setup(authenticated = false) {
  TestBed.configureTestingModule({
    imports: [LandingComponent],
    providers: [
      provideRouter([]),
      provideHttpClient(),
      provideHttpClientTesting(),
      { provide: AuthService, useValue: { isAuthenticated: () => authenticated } },
    ],
  });
  const httpMock = TestBed.inject(HttpTestingController);
  const fixture = TestBed.createComponent(LandingComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, httpMock };
}

describe('LandingComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('renders hero copy, trust badges, sample preview label, and role portal links', () => {
    const { fixture, httpMock } = setup(false);
    httpMock.expectOne('/actuator/health').flush({ status: 'UP' });
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Money moves once. Ledgers stay forever.');
    expect(text).toContain('NUMERIC(19,4) + BigDecimal');
    expect(text).toContain('Idempotency-Key SHA-256');
    expect(text).toContain('FOR UPDATE Lock Order');
    expect(text).toContain('SAMPLE PREVIEW');
    expect(text).toContain('RECON: HEALTHY');
    expect(text).toContain('DR = CR');
    expect(text).toContain('GATEWAY: UP');

    const links = Array.from(fixture.nativeElement.querySelectorAll('a')) as HTMLAnchorElement[];
    const hrefs = links.map((a) => a.getAttribute('href'));
    expect(hrefs).toContain('/auth/login');
    expect(hrefs).toContain('/app/dashboard');
    expect(hrefs).toContain('/app/merchant');
    expect(hrefs).toContain('/app/admin');
    httpMock.verify();
  });

  it('links Launch Live App to /app/dashboard when authenticated and opens OpenAPI modal', () => {
    const { fixture, component, httpMock } = setup(true);
    httpMock.expectOne('/actuator/health').flush({ status: 'UP' });
    fixture.detectChanges();

    const launchLink = Array.from(fixture.nativeElement.querySelectorAll('a')).find(
      (a) => (a as HTMLAnchorElement).textContent?.trim() === 'Launch Live App'
    ) as HTMLAnchorElement;
    expect(launchLink.getAttribute('href')).toBe('/app/dashboard');

    const exploreBtn = Array.from(fixture.nativeElement.querySelectorAll('button')).find(
      (b) => (b as HTMLButtonElement).textContent?.trim() === 'Explore API Catalog'
    ) as HTMLButtonElement;
    exploreBtn.click();
    fixture.detectChanges();

    expect(component.openApiOpen()).toBe(true);
    expect(fixture.nativeElement.querySelector('[role="dialog"]')).not.toBeNull();
    httpMock.verify();
  });

  it('gracefully shows GATEWAY: OFFLINE when /actuator/health fails', () => {
    const { fixture, component, httpMock } = setup(false);
    httpMock.expectOne('/actuator/health').error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(component.healthState()).toBe('offline');
    expect(fixture.nativeElement.textContent).toContain('GATEWAY: OFFLINE');
    httpMock.verify();
  });

  it('supports Dark and Light theme attribute toggling without breaking render', () => {
    const { fixture, httpMock } = setup(false);
    httpMock.expectOne('/actuator/health').flush({ status: 'UP' });

    document.documentElement.setAttribute('data-theme', 'dark');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.gradient-title')).not.toBeNull();

    document.documentElement.setAttribute('data-theme', 'light');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.portal-grid')).not.toBeNull();
    expect(fixture.nativeElement.querySelector('.bento-grid')).not.toBeNull();

    document.documentElement.removeAttribute('data-theme');
    httpMock.verify();
  });
});
