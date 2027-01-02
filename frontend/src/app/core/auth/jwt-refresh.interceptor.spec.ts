import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { forkJoin } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthResponse } from './auth.models';
import { AuthService } from './auth.service';
import { jwtRefreshInterceptor, resetRefreshInterceptorState } from './jwt-refresh.interceptor';

const INITIAL_AUTH: AuthResponse = {
  accessToken: 'old-access-token',
  refreshToken: 'old-refresh-token',
  tokenType: 'Bearer',
  expiresIn: 900,
  refreshTokenExpiresAt: '2027-01-09T00:00:00Z',
  user: {
    id: 'u-1',
    email: 'alice@payflow.dev',
    fullName: 'Alice Rivera',
    status: 'ACTIVE',
    roles: ['ROLE_USER'],
    createdAt: '2027-01-01T00:00:00Z',
  },
};

const REFRESHED_AUTH: AuthResponse = {
  ...INITIAL_AUTH,
  accessToken: 'new-access-token',
  refreshToken: 'new-refresh-token',
};

describe('jwtRefreshInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  let authService: AuthService;
  let navigateSpy: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    localStorage.clear();
    resetRefreshInterceptorState();
    navigateSpy = vi.fn().mockResolvedValue(true);

    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([jwtRefreshInterceptor])),
        provideHttpClientTesting(),
        { provide: Router, useValue: { navigate: navigateSpy } },
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    authService = TestBed.inject(AuthService);

    authService.login({ email: 'alice@payflow.dev', password: 'StrongPassword!123' }).subscribe();
    httpMock.expectOne('/api/v1/auth/login').flush(INITIAL_AUTH);
  });

  afterEach(() => {
    httpMock.verify();
    resetRefreshInterceptorState();
    localStorage.clear();
  });

  it('queues 3 concurrent 401 requests behind a single refresh call and retries all 3', () => {
    const results: unknown[] = [];
    forkJoin([
      http.get('/api/v1/accounts'),
      http.get('/api/v1/payments'),
      http.get('/api/v1/auth/me'),
    ]).subscribe((res) => results.push(...res));

    const r1 = httpMock.expectOne('/api/v1/accounts');
    const r2 = httpMock.expectOne('/api/v1/payments');
    const r3 = httpMock.expectOne('/api/v1/auth/me');

    expect(r1.request.headers.get('Authorization')).toBe('Bearer old-access-token');
    expect(r2.request.headers.get('Authorization')).toBe('Bearer old-access-token');
    expect(r3.request.headers.get('Authorization')).toBe('Bearer old-access-token');

    r1.flush({ errorCode: 'EXPIRED_TOKEN' }, { status: 401, statusText: 'Unauthorized' });
    r2.flush({ errorCode: 'EXPIRED_TOKEN' }, { status: 401, statusText: 'Unauthorized' });
    r3.flush({ errorCode: 'EXPIRED_TOKEN' }, { status: 401, statusText: 'Unauthorized' });

    // Exactly ONE refresh request should have been issued
    const refreshReq = httpMock.expectOne('/api/v1/auth/refresh');
    expect(refreshReq.request.body).toEqual({ refreshToken: 'old-refresh-token' });
    refreshReq.flush(REFRESHED_AUTH);

    // All 3 original requests retried with the new access token
    const retry1 = httpMock.expectOne('/api/v1/accounts');
    const retry2 = httpMock.expectOne('/api/v1/payments');
    const retry3 = httpMock.expectOne('/api/v1/auth/me');
    expect(retry1.request.headers.get('Authorization')).toBe('Bearer new-access-token');
    expect(retry2.request.headers.get('Authorization')).toBe('Bearer new-access-token');
    expect(retry3.request.headers.get('Authorization')).toBe('Bearer new-access-token');

    retry1.flush(['wallet-1']);
    retry2.flush(['payment-1']);
    retry3.flush({ id: 'u-1' });

    expect(results).toEqual([['wallet-1'], ['payment-1'], { id: 'u-1' }]);
  });

  it('clears session, errors queued requests, and redirects to login if refresh fails', () => {
    const errors: number[] = [];
    http.get('/api/v1/accounts').subscribe({ error: (e) => errors.push(e.status) });
    http.get('/api/v1/payments').subscribe({ error: (e) => errors.push(e.status) });

    httpMock.expectOne('/api/v1/accounts').flush({}, { status: 401, statusText: 'Unauthorized' });
    httpMock.expectOne('/api/v1/payments').flush({}, { status: 401, statusText: 'Unauthorized' });

    const refreshReq = httpMock.expectOne('/api/v1/auth/refresh');
    refreshReq.flush({ errorCode: 'INVALID_REFRESH_TOKEN' }, { status: 401, statusText: 'Unauthorized' });

    expect(errors).toEqual([401, 401]);
    expect(authService.isAuthenticated()).toBe(false);
    expect(navigateSpy).toHaveBeenCalledWith(['/auth/login']);
  });
});
