import { Routes } from '@angular/router';

/**
 * Route areas (docs/16 section 5.1), added as features are built:
 *   public: /, /register, /booking/review, /booking/payment/:reference,
 *           /booking/confirmation/:reference, /booking/lookup
 *   admin:  /admin/** (lazy-loaded, guarded; backend enforces all authorisation)
 */
export const routes: Routes = [
  { path: 'admin', loadChildren: () => import('./admin/admin.routes').then((m) => m.ADMIN_ROUTES) },
  // The public routes end with a '**' not-found page (QA D-13); every public path must also be listed in
  // public/_redirects so Cloudflare Pages serves it with HTTP 200 (anything else gets 404.html with HTTP 404).
  { path: '', loadChildren: () => import('./public/public.routes').then((m) => m.PUBLIC_ROUTES) },
];
