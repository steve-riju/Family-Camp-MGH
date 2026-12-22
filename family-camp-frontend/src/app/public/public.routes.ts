import { Routes } from '@angular/router';

import { PublicShellComponent } from './shell/public-shell.component';

/** Public site (docs/16 §5.1), English + Tamil. The backend enforces every rule; these pages only guide. */
export const PUBLIC_ROUTES: Routes = [
  {
    path: '',
    component: PublicShellComponent,
    children: [
      { path: '', pathMatch: 'full', loadComponent: () => import('./home/home.component').then((m) => m.HomeComponent) },
      { path: 'register', loadComponent: () => import('./register/register.component').then((m) => m.RegisterComponent) },
      { path: 'booking/review', loadComponent: () => import('./review/review.component').then((m) => m.ReviewComponent) },
      {
        path: 'booking/payment/:reference',
        loadComponent: () => import('./payment/payment.component').then((m) => m.PaymentComponent),
      },
      {
        path: 'booking/confirmation/:reference',
        loadComponent: () => import('./confirmation/confirmation.component').then((m) => m.ConfirmationComponent),
      },
      {
        path: 'privacy', data: { doc: 'privacy-notice' }, title: 'Privacy notice',
        loadComponent: () => import('./legal/legal-page.component').then((m) => m.LegalPageComponent),
      },
      {
        path: 'refund-policy', data: { doc: 'refund-policy' }, title: 'Cancellation and refund policy',
        loadComponent: () => import('./legal/legal-page.component').then((m) => m.LegalPageComponent),
      },
      { path: 'booking/lookup', loadComponent: () => import('./lookup/lookup.component').then((m) => m.LookupComponent) },
    ],
  },
];
