import { Routes } from '@angular/router';

import { adminAuthGuard } from './core/admin-auth.guard';

/** Lazy admin area (English only). The guard is UX only; the backend authorises every call. */
export const ADMIN_ROUTES: Routes = [
  {
    path: 'login',
    title: 'Admin sign in',
    loadComponent: () => import('./login/admin-login.component').then((m) => m.AdminLoginComponent),
  },
  {
    path: 'unavailable',
    title: 'Server unavailable',
    loadComponent: () =>
      import('./connection/admin-unavailable.component').then((m) => m.AdminUnavailableComponent),
  },
  {
    path: '',
    canActivate: [adminAuthGuard],
    loadComponent: () => import('./shell/admin-shell.component').then((m) => m.AdminShellComponent),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'dashboard' },
      {
        path: 'dashboard',
        title: 'Dashboard',
        loadComponent: () => import('./dashboard/dashboard.component').then((m) => m.DashboardComponent),
      },
      {
        path: 'bookings',
        title: 'Bookings',
        loadComponent: () => import('./bookings/bookings-list.component').then((m) => m.BookingsListComponent),
      },
      {
        path: 'participants',
        title: 'Participants',
        loadComponent: () => import('./participants/participants.component').then((m) => m.ParticipantsComponent),
      },
      {
        path: 'bookings/:reference/edit',
        title: 'Edit booking',
        loadComponent: () => import('./bookings/booking-edit.component').then((m) => m.BookingEditComponent),
      },
      {
        path: 'bookings/:reference',
        title: 'Booking',
        loadComponent: () => import('./bookings/booking-detail.component').then((m) => m.BookingDetailComponent),
      },
      {
        path: 'allocation',
        title: 'Room allocation',
        loadComponent: () => import('./allocation/allocation.component').then((m) => m.AllocationComponent),
      },
      {
        path: 'reports',
        title: 'Reports',
        loadComponent: () => import('./reports/reports.component').then((m) => m.ReportsComponent),
      },
      {
        path: 'reports/:code',
        title: 'Report',
        loadComponent: () => import('./reports/reports.component').then((m) => m.ReportsComponent),
      },
      {
        path: 'payment-reviews',
        title: 'Payment reviews',
        loadComponent: () => import('./payments/review-queue.component').then((m) => m.ReviewQueueComponent),
      },
      {
        path: 'payment-reviews/:id',
        title: 'Payment review',
        loadComponent: () => import('./payments/review-detail.component').then((m) => m.ReviewDetailComponent),
      },
      {
        path: 'gift-offerings',
        title: 'Standalone gift offerings',
        loadComponent: () => import('./gift-offerings/gift-offerings-list.component').then((m) => m.GiftOfferingsListComponent),
      },
      {
        path: 'gift-offerings/:id',
        title: 'Standalone gift offering',
        loadComponent: () => import('./gift-offerings/gift-offering-detail.component').then((m) => m.GiftOfferingDetailComponent),
      },
      {
        path: 'notifications',
        title: 'Notifications',
        loadComponent: () => import('./notifications/notifications.component').then((m) => m.NotificationsComponent),
      },
      {
        path: 'settings/event',
        title: 'Event settings',
        loadComponent: () => import('./settings/event-settings.component').then((m) => m.EventSettingsComponent),
      },
      {
        path: 'settings/registration',
        title: 'Registration settings',
        loadComponent: () =>
          import('./settings/registration-settings.component').then((m) => m.RegistrationSettingsComponent),
      },
      {
        path: 'pricing',
        title: 'Pricing',
        loadComponent: () => import('./pricing/pricing.component').then((m) => m.PricingComponent),
      },
      {
        path: 'accommodation',
        title: 'Buildings & rooms',
        loadComponent: () => import('./accommodation/accommodation.component').then((m) => m.AccommodationComponent),
      },
      {
        path: 'account',
        title: 'Profile and password',
        loadComponent: () => import('./account/account.component').then((m) => m.AccountComponent),
      },
      {
        path: 'admins',
        title: 'Administrators',
        loadComponent: () => import('./admins/admins.component').then((m) => m.AdminsComponent),
      },
      {
        path: 'backup',
        title: 'Database backup',
        loadComponent: () => import('./backup/backup.component').then((m) => m.BackupComponent),
      },
      {
        path: 'inventory',
        title: 'Inventory',
        loadComponent: () => import('./inventory/inventory.component').then((m) => m.InventoryComponent),
      },
    ],
  },
];
