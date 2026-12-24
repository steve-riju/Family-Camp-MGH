import { HttpContextToken, HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { Observable, TimeoutError, catchError, retry, throwError, timeout, timer } from 'rxjs';

import { isOnline } from '../ui/network-status.service';
import { ApiError, ApiResponse } from './api-response';

/**
 * Opt-in automatic retry for safe, idempotent reads (camp info, pricing, availability).
 * Never set it on POSTs: payments and bookings rely on their own idempotency keys and explicit user retries.
 */
export const RETRY_SAFE = new HttpContextToken<boolean>(() => false);

/** Requests that take longer than this fail with TIMEOUT (the server may still finish; callers must not assume failure). */
export const REQUEST_TIMEOUT_MS = 30_000;
const DOWNLOAD_TIMEOUT_MS = 120_000;
const RETRY_DELAYS_MS = [1_000, 3_000];

/** Codes produced here when there is no backend envelope (the backend's own codes pass through unchanged). */
export const CLIENT_ERROR_MESSAGES: Record<string, string> = {
  OFFLINE: 'Your internet connection appears to be unavailable. Please reconnect and try again.',
  NETWORK_ERROR: "We're unable to connect to the booking server right now. Please check your internet connection and try again.",
  TIMEOUT: 'The server is taking longer than expected to respond. Please try again.',
  SERVICE_UNAVAILABLE: 'The booking server is temporarily unavailable. Please try again in a few minutes.',
  RATE_LIMITED: 'Too many requests. Please wait a minute and try again.',
  VALIDATION_ERROR: 'Some details are not valid. Please check the form and try again.',
  UNAUTHENTICATED: 'Your session has ended. Please sign in again.',
  DATA_CONFLICT: 'This information was changed by someone else. Reload the page and try again.',
  FORBIDDEN: 'You do not have permission to do this.',
  NOT_FOUND: 'The requested item was not found.',
  INTERNAL_ERROR:
    'Something went wrong while processing your request. Please try again later. If the problem continues, contact the camp organising team.',
  UNKNOWN_ERROR: 'Something went wrong. Please try again.',
};

/**
 * Converts every HTTP failure into an {@link ApiError} so callers handle one error shape, adds a request timeout
 * and retries only requests marked {@link RETRY_SAFE} (GET) when the server could not be reached.
 * While the browser reports no network at all, requests fail at once with OFFLINE instead of being sent
 * (nothing reaches the server, so nothing can have been saved or paid).
 */
export const apiErrorInterceptor: HttpInterceptorFn = (req, next) => {
  if (!isOnline()) {
    return throwError(() => client('OFFLINE', 0));
  }
  const limit = req.responseType === 'blob' ? DOWNLOAD_TIMEOUT_MS : REQUEST_TIMEOUT_MS;
  let result: Observable<never> | ReturnType<typeof next> = next(req).pipe(timeout({ each: limit }));
  if (req.method === 'GET' && req.context.get(RETRY_SAFE)) {
    result = result.pipe(
      retry({
        count: RETRY_DELAYS_MS.length,
        delay: (err: unknown, attempt: number) =>
          isUnreachable(err) ? timer(RETRY_DELAYS_MS[attempt - 1]) : throwError(() => err),
      }),
    );
  }
  return result.pipe(catchError((err: unknown) => throwError(() => toApiError(err, req))));
};

function isUnreachable(err: unknown): boolean {
  if (err instanceof TimeoutError) {
    return true;
  }
  return err instanceof HttpErrorResponse && [0, 502, 503, 504].includes(err.status) && !hasEnvelope(err);
}

function hasEnvelope(err: HttpErrorResponse): boolean {
  const body = err.error as ApiResponse<unknown> | null;
  return !!(body && typeof body === 'object' && body.success === false && body.error?.code);
}

export function toApiError(err: unknown, _req?: HttpRequest<unknown>): ApiError {
  if (err instanceof TimeoutError) {
    return client('TIMEOUT', 0);
  }
  if (!(err instanceof HttpErrorResponse)) {
    return client('UNKNOWN_ERROR', 0);
  }
  if (err.status === 0) {
    // No response at all: offline, DNS/TLS failure, server down, or a CORS/proxy misconfiguration.
    return client(typeof navigator !== 'undefined' && navigator.onLine === false ? 'OFFLINE' : 'NETWORK_ERROR', 0);
  }
  const body = err.error as ApiResponse<unknown> | null;
  const requestId = body?.meta?.requestId ?? err.headers?.get('X-Request-Id') ?? undefined;
  if (hasEnvelope(err)) {
    return new ApiError(body!.error!.code, body!.error!.message, err.status, body!.error!.fieldErrors ?? {}, requestId);
  }
  // No backend envelope: the response came from a proxy/gateway, not from the application.
  if (err.status === 500 || err.status === 502 || err.status === 503 || err.status === 504) {
    return client('SERVICE_UNAVAILABLE', err.status, requestId);
  }
  const byStatus: Record<number, string> = {
    400: 'VALIDATION_ERROR', 401: 'UNAUTHENTICATED', 403: 'FORBIDDEN', 404: 'NOT_FOUND', 409: 'DATA_CONFLICT', 429: 'RATE_LIMITED',
  };
  return client(byStatus[err.status] ?? 'UNKNOWN_ERROR', err.status, requestId);
}

function client(code: string, status: number, requestId?: string): ApiError {
  return new ApiError(code, CLIENT_ERROR_MESSAGES[code] ?? CLIENT_ERROR_MESSAGES['UNKNOWN_ERROR'], status, {}, requestId);
}

/** True when the failure means "could not reach the server" rather than a business or validation answer. */
export function isConnectionError(err: unknown): boolean {
  return err instanceof ApiError && ['OFFLINE', 'NETWORK_ERROR', 'TIMEOUT', 'SERVICE_UNAVAILABLE'].includes(err.code);
}
