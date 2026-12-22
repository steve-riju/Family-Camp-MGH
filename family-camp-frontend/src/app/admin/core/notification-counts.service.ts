import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router } from '@angular/router';
import { EMPTY, catchError, filter, startWith, switchMap } from 'rxjs';

import { AdminApiService } from './admin-api.service';
import { NotificationCounts } from './admin.models';

/**
 * Unread notifications and open payment reviews for the admin shell badges. Refreshed on every admin navigation
 * and after actions, deliberately not on a timer: background polling would keep an idle session alive forever
 * and defeat session expiry (decision 26).
 */
@Injectable({ providedIn: 'root' })
export class NotificationCountsService {
  private readonly api = inject(AdminApiService);
  private readonly router = inject(Router);
  readonly counts = signal<NotificationCounts>({ unread: 0, openReviews: 0 });

  /** Follows navigation for the lifetime of the caller (the admin shell). */
  start(destroyRef: DestroyRef): void {
    this.router.events
      .pipe(
        filter((e) => e instanceof NavigationEnd),
        startWith(null),
        switchMap(() => this.api.getNotificationCounts().pipe(catchError(() => EMPTY))),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe((c) => this.counts.set(c));
  }

  refresh(): void {
    this.api.getNotificationCounts().pipe(catchError(() => EMPTY)).subscribe((c) => this.counts.set(c));
  }
}
