import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { BehaviorSubject, catchError, filter, switchMap, take, throwError } from 'rxjs';
import { AuthService } from './auth.service';

const PUBLIC_AUTH_PATHS = ['/api/v1/auth/login', '/api/v1/auth/register', '/api/v1/auth/refresh'];

interface RefreshResult {
  status: 'idle' | 'success' | 'failed';
  token: string | null;
  error?: unknown;
}

let refreshInFlight = false;
const refreshSubject = new BehaviorSubject<RefreshResult>({ status: 'idle', token: null });

export function resetRefreshInterceptorState(): void {
  refreshInFlight = false;
  refreshSubject.next({ status: 'idle', token: null });
}

function isPublicAuthUrl(url: string): boolean {
  return PUBLIC_AUTH_PATHS.some((path) => url.includes(path));
}

export const jwtRefreshInterceptor: HttpInterceptorFn = (req, next) => {
  const authService = inject(AuthService);
  const router = inject(Router);

  if (isPublicAuthUrl(req.url)) {
    return next(req);
  }

  const accessToken = authService.accessToken();
  const authReq = accessToken
    ? req.clone({ setHeaders: { Authorization: `Bearer ${accessToken}` } })
    : req;

  return next(authReq).pipe(
    catchError((error: unknown) => {
      if (!(error instanceof HttpErrorResponse) || error.status !== 401 || !authService.refreshToken()) {
        return throwError(() => error);
      }

      if (!refreshInFlight) {
        refreshInFlight = true;
        refreshSubject.next({ status: 'idle', token: null });

        return authService.refresh().pipe(
          switchMap((response) => {
            refreshInFlight = false;
            refreshSubject.next({ status: 'success', token: response.accessToken });
            const retried = req.clone({
              setHeaders: { Authorization: `Bearer ${response.accessToken}` },
            });
            return next(retried);
          }),
          catchError((refreshErr) => {
            refreshInFlight = false;
            authService.clearSession();
            refreshSubject.next({ status: 'failed', token: null, error: refreshErr });
            void router.navigate(['/auth/login']);
            return throwError(() => refreshErr);
          })
        );
      }

      // Queue concurrent 401 requests behind the single in-flight refresh call.
      return refreshSubject.pipe(
        filter((result) => result.status !== 'idle'),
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
