import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { AdminApiService } from '../core/admin-api.service';
import { AdminAccount } from '../core/admin.models';
import { applyServerErrors, serverError } from '../core/format';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

/** Add administrator. The password is never entered here: the server applies the shared initial password. */
@Component({
  selector: 'app-add-admin-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule, MatProgressBarModule, BusyLabelComponent],
  template: `
    <h2 mat-dialog-title>Add administrator</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Name</mat-label>
          <input matInput formControlName="displayName" maxlength="100" cdkFocusInitial autocomplete="off" />
          <mat-error>Enter their name.</mat-error>
        </mat-form-field>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Username</mat-label>
          <input matInput formControlName="username" maxlength="64" autocomplete="off" autocapitalize="none" spellcheck="false" />
          <mat-hint>Used to sign in. 3–64 letters, digits, dots, underscores or hyphens.</mat-hint>
          @if (serverError(form.controls.username); as e) { <mat-error>{{ e }}</mat-error> }
          @else { <mat-error>Use 3–64 letters, digits, dots, underscores or hyphens.</mat-error> }
        </mat-form-field>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Email (optional)</mat-label>
          <input matInput type="email" formControlName="email" maxlength="254" autocomplete="off" />
          @if (serverError(form.controls.email); as e) { <mat-error>{{ e }}</mat-error> }
          @else { <mat-error>Enter a valid email address.</mat-error> }
        </mat-form-field>
        <div class="am-keynote">
          <mat-icon aria-hidden="true">key</mat-icon>
          <div>
            <strong>They will sign in with the shared initial password.</strong>
            <p>It is set on the server (the same one used for the first administrator) and is never shown here.
              Share it with them privately, and ask them to set their own password from <em>Profile and password</em> after signing in.</p>
          </div>
        </div>
        @if (error()) {
          <p class="form-error" role="alert">{{ error() }}</p>
        }
      </mat-dialog-content>
      @if (busy()) {
        <mat-progress-bar mode="indeterminate" />
      }
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close [disabled]="busy()">Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="busy()"><app-busy [busy]="busy()" busyText="Adding…">Add administrator</app-busy></button>
      </mat-dialog-actions>
    </form>
  `,
})
export class AddAdminDialogComponent {
  private readonly api = inject(AdminApiService);
  private readonly ref = inject(MatDialogRef<AddAdminDialogComponent, AdminAccount>);
  private readonly fb = inject(FormBuilder);

  readonly serverError = serverError;
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly form = this.fb.nonNullable.group({
    displayName: ['', [Validators.required, Validators.maxLength(100)]],
    username: ['', [Validators.required, Validators.pattern(/^[A-Za-z0-9._-]{3,64}$/)]],
    email: ['', [Validators.email, Validators.maxLength(254)]],
  });

  save(): void {
    if (this.form.invalid || this.busy()) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    this.busy.set(true);
    this.error.set(null);
    this.ref.disableClose = true;
    this.api
      .createAdmin({ displayName: v.displayName.trim(), username: v.username.trim(), email: v.email.trim() || null })
      .subscribe({
        next: (created) => this.ref.close(created),
        error: (err: unknown) => {
          this.busy.set(false);
          this.ref.disableClose = false;
          this.error.set(applyServerErrors(this.form, err));
        },
      });
  }
}

/** Remove (disable) another administrator. Typing the username guards against removing the wrong person. */
@Component({
  selector: 'app-remove-admin-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule, MatProgressBarModule, BusyLabelComponent],
  template: `
    <h2 mat-dialog-title>Remove administrator?</h2>
    <form [formGroup]="form" (ngSubmit)="remove()" novalidate>
      <mat-dialog-content>
        <div class="am-target">
          <span class="acc-avatar acc-avatar--sm" aria-hidden="true">{{ initials }}</span>
          <div>
            <strong>{{ data.displayName }}</strong>
            <span class="muted">{{ data.username }}</span>
          </div>
        </div>
        <ul class="am-effects">
          <li>They are signed out everywhere immediately.</li>
          <li>They can no longer sign in to the admin portal.</li>
          <li>Their past actions stay in the records and audit history.</li>
        </ul>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Reason (optional, recorded in the audit log)</mat-label>
          <textarea matInput formControlName="reason" rows="2" maxlength="500"></textarea>
        </mat-form-field>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Type {{ data.username }} to confirm</mat-label>
          <input matInput formControlName="confirm" autocomplete="off" autocapitalize="none" spellcheck="false" cdkFocusInitial />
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
        <button mat-flat-button color="warn" type="submit" [disabled]="!confirmed() || busy()"><app-busy [busy]="busy()" busyText="Removing…">Remove access</app-busy></button>
      </mat-dialog-actions>
    </form>
  `,
})
export class RemoveAdminDialogComponent {
  readonly data = inject<AdminAccount>(MAT_DIALOG_DATA);
  private readonly api = inject(AdminApiService);
  private readonly ref = inject(MatDialogRef<RemoveAdminDialogComponent, AdminAccount>);
  private readonly fb = inject(FormBuilder);

  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly form = this.fb.nonNullable.group({ reason: ['', Validators.maxLength(500)], confirm: [''] });
  private readonly typed = toSignal(this.form.controls.confirm.valueChanges, { initialValue: '' });
  readonly confirmed = computed(() => this.typed().trim().toLowerCase() === this.data.username.toLowerCase());
  readonly initials = this.data.displayName
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0]!.toUpperCase())
    .join('');

  remove(): void {
    if (!this.confirmed() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.ref.disableClose = true;
    const reason = this.form.controls.reason.value.trim() || null;
    this.api.disableAdmin(this.data.id, this.data.version, reason).subscribe({
      next: (updated) => this.ref.close(updated),
      error: (err: unknown) => {
        this.busy.set(false);
        this.ref.disableClose = false;
        this.error.set(applyServerErrors(null, err));
      },
    });
  }
}
