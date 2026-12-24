import { Component, computed, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { AdminAuthService } from '../core/admin-auth.service';
import { applyServerErrors, serverError } from '../core/format';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

const MIN = 8;
const MAX = 128;

function matchesNew(group: AbstractControl): ValidationErrors | null {
  const next = group.get('newPassword')?.value;
  const confirm = group.get('confirmPassword')?.value;
  return confirm && next !== confirm ? { mismatch: true } : null;
}

/** Profile and Change Password. Rules are re-checked by the server (current password, reuse, length). */
@Component({
  selector: 'app-account',
  standalone: true,
  imports: [ReactiveFormsModule, MatFormFieldModule, MatInputModule, MatButtonModule, MatIconModule, BusyLabelComponent],
  template: `
    <h1 class="page-title">Profile and password</h1>
    <div class="acc">
      <section class="acc-card acc-card--who" aria-label="Your account">
        <span class="acc-avatar" aria-hidden="true">{{ initials() }}</span>
        <div>
          <p class="acc-name">{{ auth.admin()?.displayName }}</p>
          <p class="muted">Signed in as <strong>{{ auth.admin()?.username }}</strong></p>
        </div>
        @if (auth.admin()?.usingInitialPassword) {
          <p class="acc-flag" role="status"><mat-icon aria-hidden="true">warning</mat-icon> Still using the shared initial password</p>
        }
      </section>

      <section class="acc-card" aria-labelledby="pw-title">
        <h2 id="pw-title" class="acc-title">Change password</h2>
        <p class="muted acc-sub">After the change, your other signed-in browsers and devices are signed out. This one stays signed in.</p>
        <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
          <mat-form-field appearance="outline" class="full-width">
            <mat-label>Current password</mat-label>
            <input matInput [type]="show() ? 'text' : 'password'" formControlName="currentPassword" autocomplete="current-password" [maxlength]="max" />
            @if (serverError(form.controls.currentPassword); as e) { <mat-error>{{ e }}</mat-error> }
            @else { <mat-error>Enter your current password.</mat-error> }
          </mat-form-field>
          <mat-form-field appearance="outline" class="full-width">
            <mat-label>New password</mat-label>
            <input matInput [type]="show() ? 'text' : 'password'" formControlName="newPassword" autocomplete="new-password" [maxlength]="max" />
            <mat-hint>At least {{ min }} characters. A short phrase is easier to remember.</mat-hint>
            @if (serverError(form.controls.newPassword); as e) { <mat-error>{{ e }}</mat-error> }
            @else if (form.controls.newPassword.hasError('minlength')) { <mat-error>Use at least {{ min }} characters.</mat-error> }
            @else { <mat-error>Enter a new password.</mat-error> }
          </mat-form-field>
          <mat-form-field appearance="outline" class="full-width">
            <mat-label>Confirm new password</mat-label>
            <input matInput [type]="show() ? 'text' : 'password'" formControlName="confirmPassword" autocomplete="new-password" [maxlength]="max" />
            @if (serverError(form.controls.confirmPassword); as e) { <mat-error>{{ e }}</mat-error> }
            @else { <mat-error>Re-enter the new password.</mat-error> }
          </mat-form-field>
          @if (mismatch()) {
            <p class="form-error" role="alert">The new passwords do not match.</p>
          }
          <button mat-button type="button" class="acc-show" (click)="show.set(!show())" [attr.aria-pressed]="show()">
            <mat-icon>{{ show() ? 'visibility_off' : 'visibility' }}</mat-icon> {{ show() ? 'Hide passwords' : 'Show passwords' }}
          </button>
          @if (error()) {
            <p class="form-error" role="alert">{{ error() }}</p>
          }
          @if (done()) {
            <p class="acc-done" role="status"><mat-icon aria-hidden="true">check_circle</mat-icon> Password changed. Your other sessions have been signed out.</p>
          }
          <div class="acc-actions">
            <button mat-flat-button color="primary" type="submit" [disabled]="busy()">
              <app-busy [busy]="busy()" busyText="Changing password…">Change password</app-busy>
            </button>
          </div>
        </form>
      </section>
    </div>
  `,
})
export class AccountComponent {
  readonly auth = inject(AdminAuthService);
  private readonly fb = inject(FormBuilder);

  readonly min = MIN;
  readonly max = MAX;
  readonly serverError = serverError;
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly done = signal(false);
  readonly show = signal(false);
  private readonly submitted = signal(false);

  readonly form = this.fb.nonNullable.group(
    {
      currentPassword: ['', [Validators.required]],
      newPassword: ['', [Validators.required, Validators.minLength(MIN), Validators.maxLength(MAX)]],
      confirmPassword: ['', [Validators.required]],
    },
    { validators: matchesNew },
  );

  readonly initials = computed(() =>
    (this.auth.admin()?.displayName ?? '?')
      .split(/\s+/)
      .filter(Boolean)
      .slice(0, 2)
      .map((w) => w[0]!.toUpperCase())
      .join(''),
  );

  mismatch(): boolean {
    return this.submitted() && this.form.hasError('mismatch');
  }

  submit(): void {
    this.submitted.set(true);
    this.done.set(false);
    this.error.set(null);
    if (this.form.invalid || this.busy()) {
      this.form.markAllAsTouched();
      return;
    }
    this.busy.set(true);
    this.auth.changePassword(this.form.getRawValue()).subscribe({
      next: () => {
        this.busy.set(false);
        this.submitted.set(false);
        this.form.reset();
        this.done.set(true);
      },
      error: (err: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(this.form, err));
      },
    });
  }
}
