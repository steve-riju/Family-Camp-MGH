import { DestroyRef, Injectable, NgZone, inject } from '@angular/core';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Observable, Subject, Subscription, first, of } from 'rxjs';

import { SessionInfo } from './admin.models';
import { AdminAuthService } from './admin-auth.service';
import { AdminSessionEvents, SessionEndReason } from './admin-session-events';
import { SessionWarningDialogComponent, SessionWarningResult } from './session-warning-dialog.component';

const WINDOW_KEY = 'fcAdminSessionWindow';
const LOGOUT_KEY = 'fcAdminSessionLogout';

interface SessionWindow {
  /** Local-clock milliseconds (server times corrected for this browser's clock offset). */
  warningAt: number;
  expiresAt: number;
}

/**
 * Inactivity UX (docs: 15 minutes idle, then a 2-minute warning). The backend is the authority: it refuses
 * idle sessions and destroys expired ones. This service only mirrors its window so the warning appears on time.
 * <ul>
 * <li>Activity = a successful admin API call (reported by adminSessionInterceptor); no polling, no keep-alive.</li>
 * <li>Tabs share the window and logout through localStorage (timestamps only, no credentials).</li>
 * <li>One timer per tab, re-armed on every change; when it fires it re-reads the shared window first.</li>
 * </ul>
 */
@Injectable({ providedIn: 'root' })
export class SessionTimeoutService {
  private readonly auth = inject(AdminAuthService);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly zone = inject(NgZone);
  private readonly events = inject(AdminSessionEvents);
  private eventSubs: Subscription | null = null;

  private idleMs = 15 * 60_000;
  private graceMs = 2 * 60_000;
  private window: SessionWindow | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private warningRef: MatDialogRef<SessionWarningDialogComponent, SessionWarningResult> | null = null;
  private warningDone: Subject<boolean> | null = null;
  private running = false;
  private ending = false;

  private readonly onStorage = (e: StorageEvent) => {
    if (e.key === LOGOUT_KEY && e.newValue) {
      this.zone.run(() => this.endLocally('signed-out'));
    } else if (e.key === WINDOW_KEY && e.newValue) {
      this.zone.run(() => this.adoptSharedWindow());
    }
  };

  /** Called by the admin shell; stops when the shell is destroyed (login page, logout). */
  start(destroyRef: DestroyRef): void {
    if (this.running) {
      return;
    }
    this.running = true;
    this.ending = false;
    window.addEventListener('storage', this.onStorage);
    this.eventSubs = new Subscription();
    this.eventSubs.add(this.events.activity$.subscribe(() => this.activity()));
    this.eventSubs.add(this.events.ended$.subscribe((reason) => this.endLocally(reason)));
    this.eventSubs.add(
      this.events.idle$.subscribe(() =>
        this.auth.session().subscribe({ next: (info) => this.sync(info), error: () => undefined }),
      ),
    );
    destroyRef.onDestroy(() => this.stop());
    if (!this.window) {
      this.adoptSharedWindow();
    } else {
      this.schedule();
    }
  }

  stop(): void {
    this.running = false;
    window.removeEventListener('storage', this.onStorage);
    this.eventSubs?.unsubscribe();
    this.eventSubs = null;
    this.clearTimer();
  }

  /** Adopt the server's window (reload, extend). */
  sync(info: SessionInfo): void {
    this.idleMs = info.idleTimeoutSeconds * 1000;
    this.graceMs = info.graceSeconds * 1000;
    const offset = Date.parse(info.serverTime) - Date.now();
    this.setWindow({ warningAt: Date.parse(info.warningAt) - offset, expiresAt: Date.parse(info.expiresAt) - offset });
  }

  /** A successful admin API call: the server has just reset its idle clock. */
  activity(): void {
    if (this.ending) {
      return;
    }
    const now = Date.now();
    this.setWindow({ warningAt: now + this.idleMs, expiresAt: now + this.idleMs + this.graceMs });
  }

  /**
   * Shows the warning (or joins the one already open). Emits true if the session was extended.
   * Used by the timer, by the guard after a reload in the warning period, and on ADMIN_SESSION_IDLE.
   */
  warn(): Observable<boolean> {
    if (this.ending) {
      return of(false);
    }
    if (this.warningDone) {
      return this.warningDone.pipe(first());
    }
    const done = new Subject<boolean>();
    this.warningDone = done;
    const end = this.window?.expiresAt ?? Date.now() + this.graceMs;
    this.warningRef = this.dialog.open(SessionWarningDialogComponent, {
      data: { expiresAt: end },
      disableClose: true,
      autoFocus: 'first-tabbable',
      width: '440px',
      maxWidth: '94vw',
      ariaLabelledBy: 'session-warning-title',
    });
    this.warningRef.afterClosed().subscribe((result) => {
      this.warningRef = null;
      this.warningDone = null;
      if (result?.kind === 'extended') {
        this.sync(result.info);
        done.next(true);
      } else if (result?.kind === 'end') {
        this.signOut('ended');
        done.next(false);
      } else if (result?.kind === 'timeout' || result?.kind === 'gone') {
        this.signOut('idle');
        done.next(false);
      } else {
        // closed because another tab extended the session
        done.next(this.window !== null && Date.now() < this.window.warningAt);
      }
      done.complete();
    });
    return done.pipe(first());
  }

  /** Fresh sign-in: forget any window left behind by an earlier session in this browser. */
  reset(): void {
    this.clearTimer();
    this.window = null;
    this.ending = false;
    localStorage.removeItem(WINDOW_KEY);
  }

  /** User-initiated sign-out (menu, End Session, countdown): server logout, then every tab. */
  signOut(reason: SessionEndReason): void {
    if (this.ending) {
      return;
    }
    this.ending = true;
    this.auth.logout().subscribe(() => {
      this.broadcastLogout();
      this.finish(reason);
    });
  }

  /** The server already ended the session (expired, revoked) or another tab signed out. */
  endLocally(reason: SessionEndReason): void {
    if (this.ending) {
      return;
    }
    this.ending = true;
    if (reason !== 'signed-out') {
      this.broadcastLogout();
    }
    this.finish(reason);
  }

  private finish(reason: SessionEndReason): void {
    this.clearTimer();
    this.window = null;
    localStorage.removeItem(WINDOW_KEY);
    this.warningRef?.close();
    this.dialog.closeAll();
    this.auth.clear();
    const returnUrl = this.router.url.startsWith('/admin/login') ? undefined : this.router.url;
    void this.router.navigate(['/admin/login'], { queryParams: { reason, returnUrl } }).then(() => {
      this.ending = false;
    });
  }

  private broadcastLogout(): void {
    localStorage.setItem(LOGOUT_KEY, String(Date.now()));
    localStorage.removeItem(LOGOUT_KEY);
  }

  private setWindow(w: SessionWindow): void {
    this.window = w;
    localStorage.setItem(WINDOW_KEY, JSON.stringify(w));
    this.afterWindowChange();
  }

  /** Another tab moved the window (activity or extend). */
  private adoptSharedWindow(): void {
    const shared = readWindow();
    if (shared && (!this.window || shared.expiresAt > this.window.expiresAt)) {
      this.window = shared;
    }
    this.afterWindowChange();
  }

  private afterWindowChange(): void {
    if (this.warningRef && this.window && Date.now() < this.window.warningAt) {
      this.warningRef.close(); // extended elsewhere
    }
    this.schedule();
  }

  private schedule(): void {
    this.clearTimer();
    if (!this.running || !this.window) {
      return;
    }
    const delay = Math.max(0, this.window.warningAt - Date.now());
    // Outside Angular so the pending timer never keeps change detection or tests "unstable".
    this.zone.runOutsideAngular(() => {
      this.timer = setTimeout(() => this.zone.run(() => this.onTimer()), Math.min(delay, 2_147_000_000));
    });
  }

  private onTimer(): void {
    this.adoptSharedWindowQuietly();
    const w = this.window;
    if (!w) {
      return;
    }
    const now = Date.now();
    if (now >= w.expiresAt) {
      this.signOut('idle');
    } else if (now >= w.warningAt) {
      this.warn().subscribe();
    } else {
      this.schedule();
    }
  }

  private adoptSharedWindowQuietly(): void {
    const shared = readWindow();
    if (shared && (!this.window || shared.expiresAt > this.window.expiresAt)) {
      this.window = shared;
    }
  }

  private clearTimer(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }
}

function readWindow(): SessionWindow | null {
  try {
    const raw = localStorage.getItem(WINDOW_KEY);
    const w = raw ? (JSON.parse(raw) as SessionWindow) : null;
    return w && typeof w.warningAt === 'number' && typeof w.expiresAt === 'number' ? w : null;
  } catch {
    return null;
  }
}
