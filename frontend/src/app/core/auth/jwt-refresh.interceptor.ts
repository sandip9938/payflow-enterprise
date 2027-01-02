import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { Subject, catchError, finalize, switchMap, take, throwError } from 'rxjs';
import { AuthService } from './auth.service';

const PUBLIC_AUTH_PATHS = ['/api/v1/auth/login', '/api/v1/auth/register', '/api/v1/auth/refresh'];

interface RefreshResult {
  status: 'success' | 'failed';
  token: string | null;
  error?: unknown;
}

let refreshInFlight = false;
let refreshSubject = new Subject<RefreshResult>();

export function resetRefreshInterceptorState(): void {
  refreshInFlight = false;
  refreshSubject.complete();
  refreshSubject = new Subject<RefreshResult>();
}

function isPublicAuthUrl(url: string): boolean {
  return PUBLIC_AUTH_PATHS.some((path) => url.includes(path));
}

export const jwtRefreshInterceptor: HttpInterceptorFn = (req, next) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  if (isPublicAuthUrl(req.url) || req.headers.has('X-API-Key')) {
    return next(req);
  }

  const accessToken = authService.accessToken();
  const hasExplicitAuth = req.headers.has('Authorization');
  const authReq = !hasExplicitAuth && accessToken
    ? req.clone({ setHeaders: { Authorization: `Bearer ${accessToken}` } })
    : req;

  return next(authReq).pipe(
    catchError((error: unknown) => {
      if (
        !(error instanceof HttpErrorResponse) ||
        error.status !== 401 ||
        hasExplicitAuth ||
        !authService.refreshToken()
      ) {
        return throwError(() => error);
      }

      if (!refreshInFlight) {
        refreshInFlight = true;
        let settled = false;

        return authService.refresh().pipe(
          switchMap((response) => {
            settled = true;
            refreshInFlight = false;
            refreshSubject.next({ status: 'success', token: response.accessToken });
            const retried = req.clone({
              setHeaders: { Authorization: `Bearer ${response.accessToken}` },
            });
            return next(retried);
          }),
          catchError((refreshErr) => {
            settled = true;
            refreshInFlight = false;
            authService.clearSession();
            refreshSubject.next({ status: 'failed', token: null, error: refreshErr });
            void router.navigate(['/auth/login']);
            return throwError(() => refreshErr);
          }),
          finalize(() => {
            if (!settled) {
              refreshInFlight = false;
              refreshSubject.next({
                status: 'failed',
                token: null,
                error: new Error('Token refresh canceled'),
              });
            }
          })
        );
      }

      // Queue concurrent 401 requests behind the single in-flight refresh call.
      return refreshSubject.pipe(
        take(1),
        switchMap((result) => {
          if (result.status === 'failed' || !result.token) {
            return throwError(() => result.error ?? error);
          }
          const retried = req.clone({ setHeaders: { Authorization: `Bearer ${result.token}` } });
          return next(retried);
        })
      );
    })
  );
};
