import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { ActivatedRoute, Router } from '@angular/router';

import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from '../core/admin-auth.service';
import { SessionTimeoutService } from '../core/session-timeout.service';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

/** Shown above the form when the admin was sent here by a session event. */
const REASONS: Record<string, { tone: 'info' | 'warn'; text: string }> = {
  idle: { tone: 'warn', text: 'You were signed out after a period of inactivity. Please sign in again to continue.' },
  expired: { tone: 'warn', text: 'Your session has expired. Please log in again.' },
  revoked: {
    tone: 'warn',
    text: 'Your session has ended because your account changed (password changed elsewhere or access removed). Please sign in again.',
  },
  ended: { tone: 'info', text: 'Your session has ended. You have been signed out.' },
  'signed-out': { tone: 'info', text: 'You have been signed out.' },
};

@Component({
  selector: 'app-admin-login',
  standalone: true,
  imports: [ReactiveFormsModule, MatCardModule, MatFormFieldModule, MatInputModule, MatButtonModule, MatProgressBarModule,
    BusyLabelComponent],
  template: `
    <main class="admin-login">
      <mat-card class="admin-login__card">
        @if (busy()) {
          <mat-progress-bar mode="indeterminate" />
        }
        @if (notice(); as n) {
          <p class="admin-login__notice" [class.admin-login__notice--warn]="n.tone === 'warn'" role="status">{{ n.text }}</p>
        }
        <mat-card-header>
          <mat-card-title>Family Camp admin</mat-card-title>
          <mat-card-subtitle>Sign in to continue</mat-card-subtitle>
        </mat-card-header>
        <form [formGroup]="form" (ngSubmit)="submit()">
          <mat-card-content>
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Username</mat-label>
              <input matInput formControlName="username" autocomplete="username" maxlength="64" />
            </mat-form-field>
            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Password</mat-label>
              <input matInput type="password" formControlName="password" autocomplete="current-password" maxlength="128" />
            </mat-form-field>
            @if (error()) {
              <p class="form-error" role="alert">{{ error() }}</p>
            }
          </mat-card-content>
          <mat-card-actions>
            <button mat-flat-button color="primary" type="submit" class="full-width" [disabled]="form.invalid || busy()">
              <app-busy [busy]="busy()" busyText="Signing in…">Sign in</app-busy>
            </button>
          </mat-card-actions>
        </form>
      </mat-card>
    </main>
  `,
})
export class AdminLoginComponent {
  private readonly fb = inject(FormBuilder);
  private readonly auth = inject(AdminAuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly session = inject(SessionTimeoutService);

  readonly notice = signal<{ tone: 'info' | 'warn'; text: string } | null>(
    REASONS[this.route.snapshot.queryParamMap.get('reason') ?? ''] ?? null,
  );

  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly form = this.fb.nonNullable.group({
    username: ['', Validators.required],
    password: ['', Validators.required],
  });

  submit(): void {
    if (this.form.invalid || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    const { username, password } = this.form.getRawValue();
    this.auth.login(username.trim(), password).subscribe({
      next: () => {
        this.busy.set(false);
        this.session.reset();
        void this.router.navigateByUrl(this.safeReturnUrl());
      },
      error: (err: unknown) => {
        this.busy.set(false);
        this.form.controls.password.reset();
        this.notice.set(null);
        this.error.set(
          err instanceof ApiError && (err.status === 0 || err.status >= 502)
            ? "We're unable to connect to the server right now. Please check your internet connection and try again."
            : err instanceof ApiError ? err.message : 'Sign-in failed.',
        );
      },
    });
  }

  /** Only same-app admin paths, never an external URL. */
  private safeReturnUrl(): string {
    const url = this.route.snapshot.queryParamMap.get('returnUrl') ?? '';
    return url.startsWith('/admin') && !url.startsWith('/admin/login') && !url.startsWith('//') ? url : '/admin';
  }
}
