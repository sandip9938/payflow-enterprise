import { HttpErrorResponse } from '@angular/common/http';

export interface FieldErrorDetail {
  field: string;
  message: string;
}

export interface ProblemDetail {
  type: string;
  title: string;
  status: number;
  detail: string;
  instance?: string;
  errorCode: string;
  correlationId: string;
  timestamp: string;
  fieldErrors?: FieldErrorDetail[];
}

const DEFAULT_TITLES: Record<number, string> = {
  0: 'Network Unavailable',
  400: 'Validation Failed',
  401: 'Unauthorized',
  403: 'Forbidden',
  404: 'Not Found',
  409: 'Conflict',
  422: 'Business Rule Rejected',
  500: 'Internal Server Error',
  502: 'Bad Gateway',
  503: 'Service Unavailable',
};

const DEFAULT_ERROR_CODES: Record<number, string> = {
  0: 'NETWORK_ERROR',
  400: 'VALIDATION_FAILED',
  401: 'UNAUTHORIZED',
  403: 'FORBIDDEN_OPERATION',
  404: 'RESOURCE_NOT_FOUND',
  409: 'CONFLICT',
  422: 'BUSINESS_RULE_VIOLATION',
  500: 'INTERNAL_ERROR',
  502: 'BAD_GATEWAY',
  503: 'SERVICE_UNAVAILABLE',
};

function sanitizeDetail(raw: unknown, status: number): string {
  if (typeof raw !== 'string' || raw.trim().length === 0) {
    return status === 0
      ? 'Unable to reach the PayFlow API Gateway. Check that services are running.'
      : 'The request could not be completed. Please retry with the correlation ID.';
  }
  // Never expose stack traces or raw Java exception lines in the UI.
  if (raw.includes('at com.') || raw.includes('at org.') || raw.includes('Exception:') || raw.includes('\n\tat ')) {
    return 'An internal error occurred. Please contact support with the correlation ID.';
  }
  return raw.trim();
}

export function parseProblemDetail(error: unknown, fallbackCorrelationId?: string): ProblemDetail {
  if (!(error instanceof HttpErrorResponse)) {
    return {
      type: 'https://api.payflow.dev/errors/unexpected-error',
      title: 'Unexpected Error',
      status: 0,
      detail: 'An unexpected client error occurred.',
      errorCode: 'UNEXPECTED_ERROR',
      correlationId: fallbackCorrelationId || 'unknown',
      timestamp: new Date().toISOString(),
    };
  }

  const headerCorrId = error.headers?.get('X-Correlation-Id') || undefined;
  const body = error.error;
  const isObj = body !== null && typeof body === 'object' && !Array.isArray(body);
  const record = isObj ? (body as Record<string, unknown>) : {};

  const status = typeof record['status'] === 'number' ? record['status'] : error.status || 0;
  const errorCode =
    typeof record['errorCode'] === 'string' && record['errorCode'].trim().length > 0
      ? record['errorCode']
      : DEFAULT_ERROR_CODES[status] || 'API_ERROR';

  const title =
    typeof record['title'] === 'string' && record['title'].trim().length > 0
      ? record['title']
      : DEFAULT_TITLES[status] || 'Request Failed';

  const detail = sanitizeDetail(record['detail'], status);

  const correlationId =
    typeof record['correlationId'] === 'string' && record['correlationId'].trim().length > 0
      ? record['correlationId']
      : headerCorrId || fallbackCorrelationId || 'unknown';

  const instance =
    typeof record['instance'] === 'string' && record['instance'].trim().length > 0
      ? record['instance']
      : error.url || undefined;

  const timestamp =
    typeof record['timestamp'] === 'string' && record['timestamp'].trim().length > 0
      ? record['timestamp']
      : new Date().toISOString();

  const type =
    typeof record['type'] === 'string' && record['type'].trim().length > 0
      ? record['type']
      : `https://api.payflow.dev/errors/${errorCode.toLowerCase().replaceAll('_', '-')}`;

  const rawFieldErrors = record['fieldErrors'];
  const fieldErrors = Array.isArray(rawFieldErrors)
    ? rawFieldErrors
        .filter(
          (item): item is { field: string; message: string } =>
            item !== null &&
            typeof item === 'object' &&
            typeof (item as Record<string, unknown>)['field'] === 'string' &&
            typeof (item as Record<string, unknown>)['message'] === 'string'
        )
        .map((item) => ({ field: item.field, message: sanitizeDetail(item.message, status) }))
    : undefined;

  return {
    type,
    title,
    status,
    detail,
    instance,
    errorCode,
    correlationId,
    timestamp,
    ...(fieldErrors && fieldErrors.length > 0 ? { fieldErrors } : {}),
  };
}
