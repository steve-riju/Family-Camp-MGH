import { Component, inject } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';

export interface ReasonDialogData {
  title: string;
  message: string;
  confirmLabel: string;
  /** Ask for a mandatory reason (audited). */
  requireReason: boolean;
  /** Extra "I understand" checkbox for irreversible actions. */
  acknowledgement?: string;
  destructive?: boolean;
}

/** Confirmation for sensitive admin actions. Closes with the reason (or '' when none is asked). */
@Component({
  selector: 'app-reason-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatCheckboxModule],
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content>
        <p class="dialog-message">{{ data.message }}</p>
        @if (data.requireReason) {
          <mat-form-field appearance="outline" class="full-width">
            <mat-label>Reason (recorded in the audit log)</mat-label>
            <textarea matInput formControlName="reason" rows="3" maxlength="500" cdkFocusInitial></textarea>
            @if (form.controls.reason.hasError('required')) {
              <mat-error>A reason is required.</mat-error>
            }
          </mat-form-field>
        }
        @if (data.acknowledgement) {
          <mat-checkbox formControlName="acknowledged">{{ data.acknowledgement }}</mat-checkbox>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button type="submit" [color]="data.destructive ? 'warn' : 'primary'" [disabled]="form.invalid">
          {{ data.confirmLabel }}
        </button>
      </mat-dialog-actions>
    </form>
  `,
})
export class ReasonDialogComponent {
  readonly data = inject<ReasonDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<ReasonDialogComponent, string>);
  private readonly fb = inject(FormBuilder);

  readonly form = this.fb.nonNullable.group({
    reason: ['', this.data.requireReason ? [Validators.required, Validators.maxLength(500)] : []],
    acknowledged: [false, this.data.acknowledgement ? [Validators.requiredTrue] : []],
  });

  submit(): void {
    if (this.form.valid) {
      this.ref.close(this.form.controls.reason.value.trim());
    }
  }
}
