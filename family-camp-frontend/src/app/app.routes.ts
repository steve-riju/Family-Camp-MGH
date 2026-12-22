import { Routes } from '@angular/router';

/**
 * Route areas (docs/16 section 5.1), added as features are built:
 *   public: /, /register, /booking/review, /booking/payment/:reference,
 *           /booking/confirmation/:reference, /booking/lookup
 *   admin:  /admin/** (lazy-loaded, guarded; backend enforces all authorisation)
 */
export const routes: Routes = [
  { path: 'admin', loadChildren: () => import('./admin/admin.routes').then((m) => m.ADMIN_ROUTES) },
  { path: '', loadChildren: () => import('./public/public.routes').then((m) => m.PUBLIC_ROUTES) },
  { path: '**', redirectTo: '' },
];
