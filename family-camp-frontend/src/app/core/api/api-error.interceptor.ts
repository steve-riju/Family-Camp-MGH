import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { catchError, throwError } from 'rxjs';

import { ApiError, ApiResponse } from './api-response';

/** Converts every HTTP failure into an {@link ApiError} so callers handle one error shape. */
export const apiErrorInterceptor: HttpInterceptorFn = (req, next) =>
  next(req).pipe(catchError((err: unknown) => throwError(() => toApiError(err))));

export function toApiError(err: unknown): ApiError {
  if (!(err instanceof HttpErrorResponse)) {
    return new ApiError('UNKNOWN_ERROR', 'Unexpected error.', 0);
  }
  if (err.status === 0) {
    return new ApiError('NETWORK_ERROR', 'Unable to reach the server. Check your connection.', 0);
  }
  const body = err.error as ApiResponse<unknown> | null;
  const requestId = body?.meta?.requestId ?? err.headers?.get('X-Request-Id') ?? undefined;
  if (body && body.success === false && body.error?.code) {
    return new ApiError(body.error.code, body.error.message, err.status, body.error.fieldErrors ?? {}, requestId);
  }
  return new ApiError('UNKNOWN_ERROR', 'Unexpected error.', err.status, {}, requestId);
}
