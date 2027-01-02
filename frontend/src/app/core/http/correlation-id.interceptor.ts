import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { ErrorStateService } from './error-state.service';
import { parseProblemDetail } from './problem-detail.model';

function createCorrelationId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `pf-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

export const correlationIdInterceptor: HttpInterceptorFn = (req, next) => {
  const errorState = inject(ErrorStateService);
  const correlationId = req.headers.get('X-Correlation-Id') || createCorrelationId();
  const cloned = req.headers.has('X-Correlation-Id')
    ? req
    : req.clone({ setHeaders: { 'X-Correlation-Id': correlationId } });

  return next(cloned).pipe(
    catchError((error: unknown) => {
      if (error instanceof HttpErrorResponse) {
        const problem = parseProblemDetail(error, correlationId);
        // Avoid flashing a global banner for silent background checks
        const isSilentKycCheck = req.url.includes('/api/v1/kyc/me') && error.status === 404;
        const isSilentMerchantCheck = req.url.includes('/api/v1/merchants/me') && error.status === 404;
        const isSilentHealthProbe = req.url.includes('/actuator/health');
        if (!isSilentKycCheck && !isSilentMerchantCheck && !isSilentHealthProbe) {
          errorState.setError(problem);
        }
      }
      return throwError(() => error);
    })
  );
};
