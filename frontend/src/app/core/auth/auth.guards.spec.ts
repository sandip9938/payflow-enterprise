import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree } from '@angular/router';
import { describe, expect, it, vi } from 'vitest';
import { authGuard, roleGuard } from './auth.guards';
import { RoleName } from './auth.models';
import { AuthService } from './auth.service';

function setupGuardEnv(authenticated: boolean, roles: RoleName[]) {
  const createUrlTree = vi.fn((commands: string[], extras?: unknown) => ({ commands, extras }) as unknown as UrlTree);
  TestBed.configureTestingModule({
    providers: [
      {
        provide: AuthService,
        useValue: {
          isAuthenticated: signal(authenticated),
          hasAnyRole: (allowed: readonly RoleName[]) => allowed.some((r) => roles.includes(r)),
        },
      },
      { provide: Router, useValue: { createUrlTree } },
    ],
  });
  return { createUrlTree };
}

const dummyRoute = {} as ActivatedRouteSnapshot;
const dummyState = { url: '/app/admin' } as RouterStateSnapshot;

describe('authGuard & roleGuard', () => {
  it('redirects unauthenticated users to /auth/login with returnUrl', () => {
    const { createUrlTree } = setupGuardEnv(false, []);
    const result = TestBed.runInInjectionContext(() => authGuard(dummyRoute, dummyState));
    expect(createUrlTree).toHaveBeenCalledWith(['/auth/login'], { queryParams: { returnUrl: '/app/admin' } });
    expect(result).toBeTruthy();
  });

  it('allows matching role and blocks unauthorized role with /forbidden', () => {
    const { createUrlTree } = setupGuardEnv(true, ['ROLE_USER']);
    const denied = TestBed.runInInjectionContext(() =>
      roleGuard(['ROLE_ADMIN', 'ROLE_AUDITOR'])(dummyRoute, dummyState)
    );
    expect(createUrlTree).toHaveBeenCalledWith(['/forbidden'], {
      queryParams: { required: 'ROLE_ADMIN,ROLE_AUDITOR' },
    });
    expect(denied).toBeTruthy();

    TestBed.resetTestingModule();
    setupGuardEnv(true, ['ROLE_AUDITOR']);
    const allowed = TestBed.runInInjectionContext(() =>
      roleGuard(['ROLE_ADMIN', 'ROLE_AUDITOR'])(dummyRoute, dummyState)
    );
    expect(allowed).toBe(true);
  });
});
