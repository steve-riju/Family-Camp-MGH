import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';

import { AdminApiService } from '../core/admin-api.service';
import { AdminAccount } from '../core/admin.models';
import { IstPipe, applyServerErrors } from '../core/format';
import { AddAdminDialogComponent, RemoveAdminDialogComponent } from './admin-dialogs.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';

/** Admin Management: list, add (shared initial password) and remove (disable). One ADMIN role (D14). */
@Component({
  selector: 'app-admins',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, MatDialogModule, MatProgressBarModule, MatSnackBarModule, IstPipe,
    SkeletonComponent, StatePanelComponent],
  template: `
    <div class="am-head">
      <h1 class="page-title">Administrators</h1>
      <button mat-flat-button color="primary" type="button" (click)="add()">
        <mat-icon>person_add</mat-icon> Add administrator
      </button>
    </div>
    <p class="muted am-lede">Everyone listed here has full access to the admin portal. Removing someone signs them out at once and keeps their history.</p>

    @if (loading() && !admins().length) {
      <app-skeleton kind="cards" [rows]="2" label="Loading administrators…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading administrators…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (active().length) {
      <ul class="am-list" aria-label="Active administrators">
        @for (a of active(); track a.id) {
          <li class="am-row">
            <span class="acc-avatar acc-avatar--sm" aria-hidden="true">{{ initialsOf(a) }}</span>
            <div class="am-who">
              <strong>{{ a.displayName }} @if (a.you) { <span class="am-you">You</span> }</strong>
              <span class="muted">{{ a.username }}@if (a.email) { · {{ a.email }} }</span>
            </div>
            <div class="am-meta">
              @if (a.usingInitialPassword) {
                <span class="am-chip am-chip--key"><mat-icon aria-hidden="true">key</mat-icon> Initial password</span>
              }
              <span class="muted">{{ a.lastLoginAt ? 'Last sign-in ' + (a.lastLoginAt | ist) : 'Never signed in' }}</span>
            </div>
            <div class="am-actions">
              @if (!a.you) {
                <button mat-stroked-button type="button" class="am-remove" (click)="remove(a)"
                  [attr.aria-label]="'Remove ' + a.displayName">Remove</button>
              }
            </div>
          </li>
        }
      </ul>
    }

    @if (removed().length) {
      <h2 class="am-sub">Removed</h2>
      <ul class="am-list am-list--off" aria-label="Removed administrators">
        @for (a of removed(); track a.id) {
          <li class="am-row">
            <span class="acc-avatar acc-avatar--sm acc-avatar--off" aria-hidden="true">{{ initialsOf(a) }}</span>
            <div class="am-who">
              <strong>{{ a.displayName }}</strong>
              <span class="muted">{{ a.username }}</span>
            </div>
            <div class="am-meta"><span class="am-chip">No access</span></div>
          </li>
        }
      </ul>
    }
  `,
})
export class AdminsComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly admins = signal<AdminAccount[]>([]);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly error = signal<string | null>(null);
  readonly active = computed(() => this.admins().filter((a) => a.status === 'ACTIVE'));
  readonly removed = computed(() => this.admins().filter((a) => a.status !== 'ACTIVE'));

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getAdmins().subscribe({
      next: (list) => {
        this.loading.set(false);
        this.admins.set(list);
      },
      error: (err: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(err, 'Administrators'));
      },
    });
  }

  add(): void {
    this.dialog
      .open(AddAdminDialogComponent, { width: '520px', maxWidth: '94vw' })
      .afterClosed()
      .subscribe((created?: AdminAccount) => {
        if (created) {
          this.snack.open(`${created.displayName} added. Share the initial password with them privately.`, 'OK', { duration: 6000 });
          this.load();
        }
      });
  }

  remove(a: AdminAccount): void {
    this.dialog
      .open(RemoveAdminDialogComponent, { data: a, width: '480px', maxWidth: '94vw' })
      .afterClosed()
      .subscribe((updated?: AdminAccount) => {
        if (updated) {
          this.snack.open(`${a.displayName} can no longer access the admin portal.`, 'OK', { duration: 5000 });
          this.load();
        }
      });
  }

  initialsOf(a: AdminAccount): string {
    return a.displayName
      .split(/\s+/)
      .filter(Boolean)
      .slice(0, 2)
      .map((w) => w[0]!.toUpperCase())
      .join('');
  }
}
