import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { AuthResponse, decodeJwtExpiryMs } from './auth.models';
import { AuthService } from './auth.service';

function fakeJwt(expEpochSeconds: number): string {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const payload = btoa(JSON.stringify({ sub: 'user-1', exp: expEpochSeconds }));
  return `${header}.${payload}.sig`;
}

const SAMPLE_AUTH: AuthResponse = {
  accessToken: fakeJwt(1_900_000_000),
  refreshToken: 'rt_initial_123',
  tokenType: 'Bearer',
  expiresIn: 900,
  refreshTokenExpiresAt: '2027-01-09T00:00:00Z',
  user: {
    id: 'u-1',
    email: 'alice@payflow.dev',
    fullName: 'Alice Rivera',
    status: 'ACTIVE',
    roles: ['ROLE_USER', 'ROLE_MERCHANT'],
    createdAt: '2027-01-01T00:00:00Z',
  },
};

describe('AuthService', () => {
  let service: AuthService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(AuthService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    localStorage.clear();
  });

  it('decodes JWT exp claim into epoch milliseconds', () => {
    expect(decodeJwtExpiryMs(fakeJwt(1_900_000_000))).toBe(1_900_000_000_000);
    expect(decodeJwtExpiryMs('not-a-jwt')).toBeNull();
  });

  it('persists session on login and evaluates roles accurately', () => {
    service.login({ email: 'alice@payflow.dev', password: 'StrongPassword!123' }).subscribe();
    const req = httpMock.expectOne('/api/v1/auth/login');
    expect(req.request.method).toBe('POST');
    req.flush(SAMPLE_AUTH);

    expect(service.isAuthenticated()).toBe(true);
    expect(service.accessToken()).toBe(SAMPLE_AUTH.accessToken);
    expect(service.hasRole('ROLE_USER')).toBe(true);
    expect(service.hasAnyRole(['ROLE_ADMIN', 'ROLE_MERCHANT'])).toBe(true);
    expect(service.hasRole('ROLE_ADMIN')).toBe(false);
    expect(localStorage.getItem('payflow-auth-session')).toContain('alice@payflow.dev');
  });

  it('clears local session on logout even if backend returns 500', () => {
    service.login({ email: 'alice@payflow.dev', password: 'StrongPassword!123' }).subscribe();
    httpMock.expectOne('/api/v1/auth/login').flush(SAMPLE_AUTH);

    service.logout().subscribe();
    const logoutReq = httpMock.expectOne('/api/v1/auth/logout');
    logoutReq.flush({ errorCode: 'INTERNAL_ERROR' }, { status: 500, statusText: 'Server Error' });

    expect(service.isAuthenticated()).toBe(false);
    expect(service.accessToken()).toBeNull();
    expect(localStorage.getItem('payflow-auth-session')).toBeNull();
  });

  it('emits an Observable error instead of throwing synchronously when no refresh token exists', () => {
    let capturedError: Error | undefined;
    expect(() => {
      service.refresh().subscribe({
        error: (err: Error) => {
          capturedError = err;
        },
      });
    }).not.toThrow();

    expect(capturedError?.message).toBe('No refresh token available');
  });
});
