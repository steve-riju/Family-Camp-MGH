import { MAT_FORM_FIELD_DEFAULT_OPTIONS, MatFormFieldDefaultOptions } from '@angular/material/form-field';
import { Routes } from '@angular/router';

import { PublicShellComponent } from './shell/public-shell.component';

/**
 * QA D-09: hints and errors take the space they need (two lines on narrow screens) instead of overflowing a fixed
 * one-line slot into the next row; .form-grid top-aligns each row so field boxes stay level.
 */
export const PUBLIC_FORM_FIELD_DEFAULTS = {
  provide: MAT_FORM_FIELD_DEFAULT_OPTIONS,
  useValue: { subscriptSizing: 'dynamic' } satisfies MatFormFieldDefaultOptions,
};

/** Public site (docs/16 §5.1), English + Tamil. The backend enforces every rule; these pages only guide. */
export const PUBLIC_ROUTES: Routes = [
  {
    path: '',
    component: PublicShellComponent,
    providers: [PUBLIC_FORM_FIELD_DEFAULTS],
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
      {
        path: 'gift-offering',
        loadComponent: () => import('./gift/gift-offering.component').then((m) => m.GiftOfferingComponent),
      },
      {
        path: 'gift-offering/receipt/:receipt',
        loadComponent: () => import('./gift/gift-receipt.component').then((m) => m.GiftReceiptComponent),
      },
      { path: 'booking/lookup', loadComponent: () => import('./lookup/lookup.component').then((m) => m.LookupComponent) },
      {
        path: '**', title: 'Page not found',
        loadComponent: () => import('./not-found/not-found.component').then((m) => m.NotFoundComponent),
      },
    ],
  },
];
