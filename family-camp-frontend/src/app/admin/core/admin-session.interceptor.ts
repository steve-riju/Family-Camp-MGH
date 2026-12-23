import { HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, tap, throwError } from 'rxjs';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from './admin-auth.service';
import { AdminConnectionService } from './admin-connection.service';
import { AdminSessionEvents, reasonFor } from './admin-session-events';

/**
 * Admin API calls only (registered outside apiErrorInterceptor, so errors are ApiError):
 * <ul>
 * <li>success: counts as activity (except the auth endpoints) and clears the connection banner;</li>
 * <li>ADMIN_SESSION_IDLE: show the expiry warning instead of signing out;</li>
 * <li>other 401: the server ended the session, so go to login with the reason;</li>
 * <li>network / 502 / 503 / 504: connection banner, never a sign-out.</li>
 * </ul>
 */
export const adminSessionInterceptor: HttpInterceptorFn = (req, next) => {
  if (!req.url.includes('/admin/')) {
    return next(req);
  }
  const auth = inject(AdminAuthService);
  const events = inject(AdminSessionEvents);
  const connection = inject(AdminConnectionService);
  const authCall = req.url.includes('/admin/auth/');
  return next(req).pipe(
    tap((event) => {
      if (event instanceof HttpResponse) {
        connection.markUp();
        if (!authCall && auth.isAuthenticated()) {
          events.activity$.next();
        }
      }
    }),
    catchError((err: unknown) => {
      if (err instanceof ApiError) {
        if (isConnectionError(err)) {
          connection.markDown();
        } else {
          connection.markUp();
        }
        const handledByCaller = authCall && !req.url.includes('/admin/auth/password');
        if (err.status === 401 && !handledByCaller && auth.isAuthenticated()) {
          if (err.code === 'ADMIN_SESSION_IDLE') {
            events.idle$.next();
          } else {
            events.ended$.next(reasonFor(err.code));
          }
        }
      }
      return throwError(() => err);
    }),
  );
};
