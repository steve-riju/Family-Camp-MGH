import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from './admin-auth.service';

/**
 * Sends the admin back to the login page when the server says the session has ended (401 on an
 * admin API other than the auth endpoints). Registered outside apiErrorInterceptor, so it sees ApiError.
 */
export const adminSessionInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AdminAuthService);
  const router = inject(Router);
  return next(req).pipe(
    catchError((err: unknown) => {
      if (
        err instanceof ApiError &&
        err.status === 401 &&
        req.url.includes('/admin/') &&
        !req.url.includes('/admin/auth/')
      ) {
        auth.clear();
        void router.navigate(['/admin/login'], { queryParams: { returnUrl: router.url } });
      }
      return throwError(() => err);
    }),
  );
};
