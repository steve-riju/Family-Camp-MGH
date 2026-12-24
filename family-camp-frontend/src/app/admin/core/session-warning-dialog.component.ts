import { Component, DestroyRef, NgZone, OnInit, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { ApiError } from '../../core/api/api-response';
import { SessionInfo } from './admin.models';
import { AdminAuthService } from './admin-auth.service';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

export type SessionWarningResult =
  | { kind: 'extended'; info: SessionInfo }
  | { kind: 'end' }
  | { kind: 'timeout' }
  | { kind: 'gone' };

/** "Session about to expire" with a live countdown. The countdown is display-only; it makes no API calls. */
@Component({
  selector: 'app-session-warning-dialog',
  standalone: true,
  imports: [MatDialogModule, MatButtonModule, MatIconModule, MatProgressBarModule, BusyLabelComponent],
  template: `
    <h2 mat-dialog-title id="session-warning-title" class="sess__title">Still there?</h2>
    <mat-dialog-content class="sess">
        <div class="sess__clock" aria-hidden="true">
          <svg viewBox="0 0 64 64">
            <circle cx="32" cy="32" r="28" class="sess__track" />
            <circle cx="32" cy="32" r="28" class="sess__arc" [style.stroke-dashoffset]="arcOffset()" />
          </svg>
          <span class="sess__time">{{ display() }}</span>
        </div>
        <p class="sess__msg">Your session is about to expire due to inactivity. Would you like to continue your session?</p>
        <p class="sess__live" role="timer" aria-live="polite">{{ spoken() }}</p>
        @if (error()) {
          <p class="form-error" role="alert">{{ error() }}</p>
        }
      </mat-dialog-content>
      @if (busy()) {
        <mat-progress-bar mode="indeterminate" />
      }
      <mat-dialog-actions class="sess__actions">
        <button mat-stroked-button type="button" (click)="end()" [disabled]="busy()">End Session</button>
        <button mat-flat-button color="primary" type="button" (click)="extend()" [disabled]="busy()" cdkFocusInitial>
          <app-busy [busy]="busy()" busyText="Extending…">Extend Session</app-busy>
        </button>
      </mat-dialog-actions>
  `,
})
export class SessionWarningDialogComponent implements OnInit {
  private readonly data = inject<{ expiresAt: number }>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<SessionWarningDialogComponent, SessionWarningResult>);
  private readonly auth = inject(AdminAuthService);
  private readonly zone = inject(NgZone);
  private readonly destroyRef = inject(DestroyRef);

  private readonly total = Math.max(1, this.data.expiresAt - Date.now());
  readonly remaining = signal(Math.max(0, this.data.expiresAt - Date.now()));
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  readonly display = computed(() => {
    const s = Math.ceil(this.remaining() / 1000);
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  });
  /** Announced every 30 s (and the last 10 s), not every tick. */
  readonly spoken = computed(() => {
    const s = Math.ceil(this.remaining() / 1000);
    return s % 30 === 0 || s <= 10 ? `${this.display()} remaining before you are signed out.` : '';
  });
  readonly arcOffset = computed(() => 176 * (1 - this.remaining() / this.total));

  ngOnInit(): void {
    this.zone.runOutsideAngular(() => {
      const id = setInterval(() => {
        const left = Math.max(0, this.data.expiresAt - Date.now());
        this.zone.run(() => {
          this.remaining.set(left);
          if (left === 0 && !this.busy()) {
            this.ref.close({ kind: 'timeout' });
          }
        });
      }, 1000);
      this.destroyRef.onDestroy(() => clearInterval(id));
    });
  }

  extend(): void {
    this.busy.set(true);
    this.error.set(null);
    this.auth.extend().subscribe({
      next: (info) => this.ref.close({ kind: 'extended', info }),
      error: (err: unknown) => {
        this.busy.set(false);
        if (err instanceof ApiError && err.status === 401) {
          this.ref.close({ kind: 'gone' });
        } else {
          this.error.set("We couldn't reach the server to extend your session. Check your connection and try again.");
        }
      },
    });
  }

  end(): void {
    this.ref.close({ kind: 'end' });
  }
}
