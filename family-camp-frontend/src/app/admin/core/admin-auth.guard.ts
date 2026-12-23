import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from './admin-auth.service';
import { reasonFor } from './admin-session-events';
import { SessionTimeoutService } from './session-timeout.service';

/**
 * UX guard only: the backend authorises every admin API call.
 * On reload it asks the server for the session state (this check does not count as activity):
 * valid → continue; in the warning period → show the warning first; none → login; unreachable → connection page.
 */
export const adminAuthGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AdminAuthService);
  const session = inject(SessionTimeoutService);
  const router = inject(Router);
  if (auth.isAuthenticated()) {
    return of(true);
  }
  const toLogin = (reason?: string) =>
    router.createUrlTree(['/admin/login'], { queryParams: { returnUrl: state.url, reason } });
  return auth.session().pipe(
    switchMap((info) => {
      session.sync(info);
      if (info.state !== 'IDLE_WARNING') {
        return of(true);
      }
      // When not extended, the session service has already signed out and navigated to login.
      return session.warn().pipe(map((extended) => extended));
    }),
    catchError((err: unknown) => {
      auth.clear();
      if (err instanceof ApiError && err.status === 401) {
        return of(toLogin(err.code === 'ADMIN_UNAUTHENTICATED' ? undefined : reasonFor(err.code)));
      }
      return of(router.createUrlTree(['/admin/unavailable'], { queryParams: { returnUrl: state.url } }));
    }),
  );
};
