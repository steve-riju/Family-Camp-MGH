import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { map, of } from 'rxjs';

import { AdminAuthService } from './admin-auth.service';

/** UX guard only: the backend authorises every admin API call. */
export const adminAuthGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AdminAuthService);
  const router = inject(Router);
  if (auth.isAuthenticated()) {
    return of(true);
  }
  return auth
    .me()
    .pipe(map((me) => (me ? true : router.createUrlTree(['/admin/login'], { queryParams: { returnUrl: state.url } }))));
};
