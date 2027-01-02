import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { describe, expect, it } from 'vitest';
import { parseProblemDetail } from './problem-detail.model';

describe('parseProblemDetail', () => {
  it('parses RFC 7807 validation error with fieldErrors and correlationId', () => {
    const err = new HttpErrorResponse({
      status: 400,
      url: '/api/v1/auth/register',
      error: {
        type: 'https://api.payflow.dev/errors/validation-failed',
        title: 'Validation Failed',
        status: 400,
        detail: 'One or more request fields failed validation.',
        instance: '/api/v1/auth/register',
        errorCode: 'VALIDATION_FAILED',
        correlationId: 'corr-400',
        timestamp: '2027-01-02T15:00:00Z',
        fieldErrors: [{ field: 'password', message: 'Password must be between 12 and 72 characters' }],
      },
    });

    const parsed = parseProblemDetail(err);
    expect(parsed.status).toBe(400);
    expect(parsed.errorCode).toBe('VALIDATION_FAILED');
    expect(parsed.correlationId).toBe('corr-400');
    expect(parsed.fieldErrors).toEqual([
      { field: 'password', message: 'Password must be between 12 and 72 characters' },
    ]);
  });

  it('sanitizes Java stack traces from error detail', () => {
    const err = new HttpErrorResponse({
      status: 500,
      error: {
        status: 500,
        title: 'Internal Server Error',
        errorCode: 'INTERNAL_ERROR',
        detail: 'java.lang.NullPointerException: boom\n\tat com.payflow.Service.run(Service.java:42)',
        correlationId: 'corr-500',
      },
    });

    const parsed = parseProblemDetail(err);
    expect(parsed.detail).not.toContain('NullPointerException');
    expect(parsed.detail).not.toContain('com.payflow');
    expect(parsed.correlationId).toBe('corr-500');
  });

  it('falls back to X-Correlation-Id header for non-JSON error responses', () => {
    const err = new HttpErrorResponse({
      status: 403,
      headers: new HttpHeaders({ 'X-Correlation-Id': 'hdr-corr-403' }),
      error: 'Forbidden',
    });

    const parsed = parseProblemDetail(err);
    expect(parsed.status).toBe(403);
    expect(parsed.errorCode).toBe('FORBIDDEN_OPERATION');
    expect(parsed.correlationId).toBe('hdr-corr-403');
  });
});
