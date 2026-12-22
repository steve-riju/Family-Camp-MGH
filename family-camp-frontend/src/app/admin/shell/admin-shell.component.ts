import { BreakpointObserver } from '@angular/cdk/layout';
import { Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { MatSidenav, MatSidenavModule } from '@angular/material/sidenav';
import { MatToolbarModule } from '@angular/material/toolbar';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { map } from 'rxjs';

import { AdminAuthService } from '../core/admin-auth.service';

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
          <span class="admin-shell__user">{{ auth.admin()?.displayName }}</span>
          <button mat-icon-button type="button" aria-label="Sign out" (click)="logout()">
            <mat-icon>logout</mat-icon>
          </button>
        </mat-toolbar>
        <main class="admin-page">
          <router-outlet />
        </main>
      </mat-sidenav-content>
    </mat-sidenav-container>
  `,
})
export class AdminShellComponent {
  readonly auth = inject(AdminAuthService);
  private readonly router = inject(Router);

  readonly isHandset = toSignal(
    inject(BreakpointObserver)
      .observe('(max-width: 959.98px)')
      .pipe(map((s) => s.matches)),
    { initialValue: false },
  );

  readonly nav = [
    { path: '/admin/dashboard', icon: 'space_dashboard', label: 'Dashboard' },
    { path: '/admin/bookings', icon: 'groups', label: 'Bookings' },
    { path: '/admin/settings/event', icon: 'event', label: 'Event settings' },
    { path: '/admin/settings/registration', icon: 'how_to_reg', label: 'Registration' },
    { path: '/admin/pricing', icon: 'payments', label: 'Pricing' },
    { path: '/admin/accommodation', icon: 'apartment', label: 'Buildings & rooms' },
    { path: '/admin/inventory', icon: 'inventory_2', label: 'Inventory' },
  ];

  closeOnHandset(drawer: MatSidenav): void {
    if (this.isHandset()) {
      void drawer.close();
    }
  }

  logout(): void {
    this.auth.logout().subscribe(() => void this.router.navigate(['/admin/login']));
  }
}
