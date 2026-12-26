import { BreakpointObserver } from '@angular/cdk/layout';
import { Component, DestroyRef, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatBadgeModule } from '@angular/material/badge';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { MatMenuModule } from '@angular/material/menu';
import { MatSidenav, MatSidenavModule } from '@angular/material/sidenav';
import { MatToolbarModule } from '@angular/material/toolbar';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { map } from 'rxjs';

import { AdminAuthService } from '../core/admin-auth.service';
import { NetworkStatusService } from '../../core/ui/network-status.service';
import { AdminConnectionService } from '../core/admin-connection.service';
import { SessionTimeoutService } from '../core/session-timeout.service';
import { NotificationCountsService } from '../core/notification-counts.service';

/** Responsive admin layout: side navigation on wide screens, slide-over drawer on phones. */
@Component({
  selector: 'app-admin-shell',
  standalone: true,
  imports: [
    RouterOutlet,
    RouterLink,
    RouterLinkActive,
    MatSidenavModule,
    MatToolbarModule,
    MatListModule,
    MatIconModule,
    MatButtonModule,
    MatBadgeModule,
    MatMenuModule,
  ],
  template: `
    <mat-sidenav-container class="admin-shell">
      <mat-sidenav #drawer [mode]="isHandset() ? 'over' : 'side'" [opened]="!isHandset()" class="admin-shell__nav">
        <div class="admin-shell__brand">MGH Family Camp</div>
        <mat-nav-list>
          @for (item of nav; track item.path) {
            <a mat-list-item [routerLink]="item.path" routerLinkActive="active-link" (click)="closeOnHandset(drawer)">
              <mat-icon matListItemIcon>{{ item.icon }}</mat-icon>
              <span matListItemTitle>{{ item.label }}</span>
              @if (item.path === '/admin/payment-reviews' && counts.counts().openReviews) {
                <span matListItemMeta class="nav-count" [attr.aria-label]="counts.counts().openReviews + ' open'">{{ counts.counts().openReviews }}</span>
              }
            </a>
          }
        </mat-nav-list>
      </mat-sidenav>
      <mat-sidenav-content>
        <mat-toolbar color="primary" class="admin-shell__toolbar">
          @if (isHandset()) {
            <button mat-icon-button type="button" aria-label="Open navigation" (click)="drawer.toggle()">
              <mat-icon>menu</mat-icon>
            </button>
          }
          <span class="admin-shell__title">Admin</span>
          <span class="spacer"></span>
          <a mat-icon-button routerLink="/admin/notifications" aria-label="Notifications"
            [matBadge]="counts.counts().unread" [matBadgeHidden]="!counts.counts().unread" matBadgeColor="warn" matBadgeSize="small">
            <mat-icon>notifications</mat-icon>
          </a>
          <button mat-button type="button" class="admin-shell__user" [matMenuTriggerFor]="account"
            [attr.aria-label]="'Account menu for ' + (auth.admin()?.displayName ?? '')">
            <mat-icon>account_circle</mat-icon>
            <span class="admin-shell__user-name">{{ auth.admin()?.displayName }}</span>
          </button>
          <mat-menu #account="matMenu" xPosition="before">
            <a mat-menu-item routerLink="/admin/account"><mat-icon>key</mat-icon><span>Profile and password</span></a>
            <button mat-menu-item type="button" (click)="logout()"><mat-icon>logout</mat-icon><span>Sign out</span></button>
          </mat-menu>
        </mat-toolbar>
        @if (!network.online()) {
          <div class="admin-banner admin-banner--net" role="alert">
            <mat-icon aria-hidden="true">wifi_off</mat-icon>
            <span>You're offline. Nothing can be saved until your internet connection is back; pages reload automatically when it returns.</span>
          </div>
        } @else if (connection.down()) {
          <div class="admin-banner admin-banner--offline" role="alert">
            <mat-icon aria-hidden="true">cloud_off</mat-icon>
            <span>We can't reach the server right now. Your session is still active; check your connection and try again.</span>
          </div>
        }
        @if (auth.admin()?.usingInitialPassword) {
          <div class="admin-banner admin-banner--key" role="status">
            <mat-icon aria-hidden="true">key</mat-icon>
            <span>You're signed in with the shared initial password. Set your own so nobody else can use this account.</span>
            <a mat-stroked-button routerLink="/admin/account">Change password</a>
          </div>
        }
        <main class="admin-page">
          <router-outlet />
        </main>
      </mat-sidenav-content>
    </mat-sidenav-container>
  `,
})
export class AdminShellComponent {
  readonly auth = inject(AdminAuthService);
  readonly counts = inject(NotificationCountsService);
  readonly connection = inject(AdminConnectionService);
  readonly network = inject(NetworkStatusService);
  private readonly session = inject(SessionTimeoutService);

  readonly isHandset = toSignal(
    inject(BreakpointObserver)
      .observe('(max-width: 959.98px)')
      .pipe(map((s) => s.matches)),
    { initialValue: false },
  );

  readonly nav = [
    { path: '/admin/dashboard', icon: 'space_dashboard', label: 'Dashboard' },
    { path: '/admin/bookings', icon: 'groups', label: 'Bookings' },
    { path: '/admin/participants', icon: 'person_search', label: 'Participants' },
    { path: '/admin/allocation', icon: 'bed', label: 'Room allocation' },
    { path: '/admin/reports', icon: 'summarize', label: 'Reports' },
    { path: '/admin/payment-reviews', icon: 'rule', label: 'Payment reviews' },
    { path: '/admin/gift-offerings', icon: 'volunteer_activism', label: 'Standalone gift offerings' },
    { path: '/admin/notifications', icon: 'notifications', label: 'Notifications' },
    { path: '/admin/settings/event', icon: 'event', label: 'Event settings' },
    { path: '/admin/settings/registration', icon: 'how_to_reg', label: 'Registration' },
    { path: '/admin/pricing', icon: 'payments', label: 'Pricing' },
    { path: '/admin/accommodation', icon: 'apartment', label: 'Buildings & rooms' },
    { path: '/admin/inventory', icon: 'inventory_2', label: 'Inventory' },
    { path: '/admin/admins', icon: 'manage_accounts', label: 'Administrators' },
    { path: '/admin/backup', icon: 'backup', label: 'Database backup' },
  ];

  constructor() {
    const destroyRef = inject(DestroyRef);
    this.counts.start(destroyRef);
    this.session.start(destroyRef);
  }

  closeOnHandset(drawer: MatSidenav): void {
    if (this.isHandset()) {
      void drawer.close();
    }
  }

  logout(): void {
    this.session.signOut('signed-out');
  }
}
