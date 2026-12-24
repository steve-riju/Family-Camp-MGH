import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterLink } from '@angular/router';

import { AdminApiService } from '../core/admin-api.service';
import { AdminNotification, NotificationPage } from '../core/admin.models';
import { NotificationCountsService } from '../core/notification-counts.service';
import { IstPipe, applyServerErrors } from '../core/format';
import { humanize } from '../core/labels';
import { ReasonDialogComponent, ReasonDialogData } from '../core/reason-dialog.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { actionError } from '../core/error-view';
import { Observable } from 'rxjs';

const SEVERITY_ICON: Record<string, string> = { INFO: 'info', WARNING: 'warning', CRITICAL: 'error' };

/** In-portal admin notifications. Unread = not yet looked at; resolving one is audited. */
@Component({
  selector: 'app-notifications',
  standalone: true,
  imports: [FormsModule, RouterLink, MatButtonModule, MatButtonToggleModule, MatIconModule, MatPaginatorModule,
    MatProgressBarModule, MatTooltipModule, IstPipe, SkeletonComponent, StatePanelComponent, BusyLabelComponent],
  template: `
    <div class="page-header">
      <h1>Notifications</h1>
      <button mat-stroked-button type="button" (click)="readAll()" [disabled]="!page()?.unread || acting() !== null">
        <app-busy [busy]="acting() === 'all'" busyText="Marking as read…"><mat-icon>done_all</mat-icon> Mark all as read</app-busy>
      </button>
    </div>

    <mat-button-toggle-group [(ngModel)]="filter" (change)="reload(0)" aria-label="Show" hideSingleSelectionIndicator class="nt-filter">
      <mat-button-toggle value="open">Needs attention</mat-button-toggle>
      <mat-button-toggle value="unread">Unread @if (page(); as p) { ({{ p.unread }}) }</mat-button-toggle>
      <mat-button-toggle value="resolved">Resolved</mat-button-toggle>
      <mat-button-toggle value="all">All</mat-button-toggle>
    </mat-button-toggle-group>

    @if (loading() && !page()) {
      <app-skeleton kind="table" [rows]="8" [columns]="3" label="Loading notifications…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading notifications…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="reload()" />
    }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (page(); as p) {
      @if (!p.items.length) {
        @if (filter === 'open') {
          <app-state-panel kind="empty" icon="notifications_none" heading="Nothing needs your attention"
            message="Late payments, payment reviews and possible duplicates will appear here." />
        } @else {
          <app-state-panel kind="no-results" icon="notifications_none" heading="No notifications in this view"
            message="Choose another view above to see other notifications." />
        }
      } @else {
        <ul class="nt-list">
          @for (n of p.items; track n.id) {
            <li class="nt-item" [class.nt-item--unread]="!n.read" [attr.data-severity]="n.severity">
              <mat-icon class="nt-icon" aria-hidden="true">{{ icon(n.severity) }}</mat-icon>
              <div class="nt-body">
                <p class="nt-title">@if (!n.read) { <span class="nt-dot" aria-label="Unread"></span> }{{ n.title }}</p>
                <p class="nt-msg">{{ n.message }}</p>
                <p class="muted nt-meta">{{ human(n.type) }} · {{ n.createdAt | ist }}
                  @if (n.status === 'RESOLVED') { · resolved {{ n.resolvedAt | ist }} }</p>
                <div class="bd-actions">
                  @if (n.reviewCaseId) {
                    <a mat-stroked-button [routerLink]="['/admin/payment-reviews', n.reviewCaseId]" (click)="markRead(n)">Open review case</a>
                  } @else if (n.bookingReference) {
                    <a mat-stroked-button [routerLink]="['/admin/bookings', n.bookingReference]" (click)="markRead(n)">Open booking</a>
                  }
                  @if (n.status !== 'RESOLVED') {
                    <button mat-button type="button" (click)="toggleRead(n)" [disabled]="acting() !== null">
                      <app-busy [busy]="acting() === n.id" busyText="Saving…">{{ n.read ? 'Mark as unread' : 'Mark as read' }}</app-busy>
                    </button>
                    @if (!n.reviewCaseOpen) {
                      <button mat-button type="button" (click)="resolve(n)" [disabled]="acting() !== null">
                        <app-busy [busy]="acting() === 'resolve-' + n.id" busyText="Resolving…">Resolve</app-busy>
                      </button>
                    }
                  }
                </div>
              </div>
            </li>
          }
        </ul>
        <mat-paginator [length]="p.total" [pageIndex]="p.page" [pageSize]="p.size" [pageSizeOptions]="[25, 50, 100]"
          (page)="onPage($event)" aria-label="Pages" />
      }
    }
  `,
})
export class NotificationsComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly counts = inject(NotificationCountsService);
  private readonly dialog = inject(MatDialog);

  readonly page = signal<NotificationPage | null>(null);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  /** The action in progress (a notification id, 'all' or 'resolve-<id>'); other actions wait for it. */
  readonly acting = signal<number | string | null>(null);
  readonly error = signal<string | null>(null);
  filter = 'open';
  private size = 25;

  ngOnInit(): void {
    this.reload(0);
  }

  reload(page = this.page()?.page ?? 0): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getNotifications(this.filter, page, this.size).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
        this.counts.refresh();
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.page.set(null);
        this.loadError.set(errorView(e, 'Notifications'));
      },
    });
  }

  onPage(e: PageEvent): void {
    this.size = e.pageSize;
    this.reload(e.pageIndex);
  }

  markRead(n: AdminNotification): void {
    if (!n.read) {
      this.api.markNotification(n.id, true).subscribe(() => this.counts.refresh());
    }
  }

  toggleRead(n: AdminNotification): void {
    this.run(n.id, this.api.markNotification(n.id, !n.read));
  }

  readAll(): void {
    this.run('all', this.api.markAllNotificationsRead());
  }

  resolve(n: AdminNotification): void {
    this.dialog
      .open<ReasonDialogComponent, ReasonDialogData, string>(ReasonDialogComponent, {
        data: { title: 'Resolve notification', message: n.title, confirmLabel: 'Resolve', requireReason: true },
        width: '480px',
        maxWidth: '95vw',
      })
      .afterClosed()
      .subscribe((reason) => {
        if (reason !== undefined) {
          this.run('resolve-' + n.id, this.api.resolveNotification(n.id, reason));
        }
      });
  }

  icon(severity: string): string {
    return SEVERITY_ICON[severity] ?? 'info';
  }

  human(code: string): string {
    return humanize(code);
  }

  /** One action at a time; the list reloads only after the server confirmed the change. */
  private run(key: number | string, request: Observable<unknown>): void {
    if (this.acting() !== null) {
      return;
    }
    this.acting.set(key);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.acting.set(null);
        this.reload();
      },
      error: (e: unknown) => {
        this.acting.set(null);
        this.error.set(actionError(e));
      },
    });
  }
}
