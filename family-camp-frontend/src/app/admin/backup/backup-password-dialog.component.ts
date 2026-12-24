import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { AdminApiService } from '../core/admin-api.service';
import { BackupStatus } from '../core/admin.models';
import { applyServerErrors, serverError } from '../core/format';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

/** Step-up before a backup: the admin re-enters their own password; the server checks it (and counts failures). */
@Component({
  selector: 'app-backup-password-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule, MatProgressBarModule, BusyLabelComponent],
  template: `
    <h2 mat-dialog-title>Confirm it's you</h2>
    <form [formGroup]="form" (ngSubmit)="start()" novalidate>
      <mat-dialog-content>
        <p class="dbk-dialog-lede">The backup contains every participant's personal details. Enter your password to create it.</p>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Your password</mat-label>
          <input matInput [type]="show() ? 'text' : 'password'" formControlName="password" maxlength="128"
            autocomplete="current-password" cdkFocusInitial />
          <button mat-icon-button matSuffix type="button" (click)="show.set(!show())"
            [attr.aria-label]="show() ? 'Hide password' : 'Show password'">
            <mat-icon>{{ show() ? 'visibility_off' : 'visibility' }}</mat-icon>
          </button>
          @if (serverError(form.controls.password); as e) { <mat-error>{{ e }}</mat-error> }
          @else { <mat-error>Enter your password.</mat-error> }
          <mat-hint>Repeated wrong passwords lock the account for 15 minutes.</mat-hint>
        </mat-form-field>
        @if (error()) {
          <p class="form-error" role="alert">{{ error() }}</p>
        }
      </mat-dialog-content>
      @if (busy()) {
        <mat-progress-bar mode="indeterminate" />
      }
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close [disabled]="busy()">Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="busy()"><app-busy [busy]="busy()" busyText="Checking password…">Create backup</app-busy></button>
      </mat-dialog-actions>
    </form>
  `,
})
export class BackupPasswordDialogComponent {
  private readonly api = inject(AdminApiService);
  private readonly ref = inject(MatDialogRef<BackupPasswordDialogComponent, BackupStatus>);

  readonly form = inject(FormBuilder).nonNullable.group({ password: ['', Validators.required] });
  readonly busy = signal(false);
  readonly show = signal(false);
  readonly error = signal<string | null>(null);
  readonly serverError = serverError;

  start(): void {
    this.error.set(null);
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.busy.set(true);
    this.ref.disableClose = true;
    this.api.startBackup(this.form.controls.password.value).subscribe({
      next: (status) => {
        this.busy.set(false);
        this.ref.close(status);
      },
      error: (err: unknown) => {
        this.busy.set(false);
        this.ref.disableClose = false;
        const message = applyServerErrors(this.form, err);
        // Field errors are shown on the field; anything else (e.g. a backup already running) goes below it.
        this.error.set(this.form.controls.password.hasError('server') ? null : message);
      },
    });
  }
}
