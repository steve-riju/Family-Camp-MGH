import { Component, inject } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';

import { ManualCollectionInput, Refund } from '../core/admin.models';
import { PaisePipe, inputToIstLocal, rupeesToPaise } from '../core/format';
import { COLLECTION_METHODS, humanize, nowIstInput } from '../core/labels';

/** Marks a recorded refund as made (outside the app). Closes with the request body. */
@Component({
  selector: 'app-refund-processed-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, PaisePipe],
  template: `
    <h2 mat-dialog-title>Mark refund as made</h2>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content>
        <p class="dialog-message">Confirm that {{ data.amountPaise | paise }} has been refunded
          ({{ human(data.method) }}). This only updates the record; nothing is sent to Razorpay.</p>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Refund reference (optional)</mat-label>
          <input matInput formControlName="reference" maxlength="100" placeholder="e.g. rfnd_… or UTR number" />
        </mat-form-field>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Refunded on (IST)</mat-label>
          <input matInput type="datetime-local" formControlName="processedAt" />
        </mat-form-field>
        <mat-form-field appearance="outline" class="full-width">
          <mat-label>Note (recorded in the audit log)</mat-label>
          <textarea matInput formControlName="reason" rows="2" maxlength="1000"></textarea>
          @if (form.controls.reason.hasError('required')) { <mat-error>A note is required.</mat-error> }
        </mat-form-field>
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid">Mark as made</button>
      </mat-dialog-actions>
    </form>
  `,
})
export class RefundProcessedDialogComponent {
  readonly data = inject<Refund>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<RefundProcessedDialogComponent>);
  readonly form = inject(FormBuilder).nonNullable.group({
    reference: [this.data.reference ?? ''],
    processedAt: [nowIstInput(), Validators.required],
    reason: ['', [Validators.required, Validators.maxLength(1000)]],
  });

  human(code: string): string {
    return humanize(code);
  }

  submit(): void {
    if (this.form.invalid) {
      return;
    }
    const v = this.form.getRawValue();
    this.ref.close({
      version: this.data.version,
      reference: v.reference.trim() || null,
      processedAt: inputToIstLocal(v.processedAt),
      reason: v.reason.trim(),
    });
  }
}

/** A12: records money collected outside checkout. Closes with the request body. */
@Component({
  selector: 'app-manual-collection-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  template: `
    <h2 mat-dialog-title>Record a manual collection</h2>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content>
        <p class="dialog-message">For money received outside the online checkout for booking {{ data }}. Razorpay
          records are not changed.</p>
        <div class="form-grid">
          <mat-form-field appearance="outline">
            <mat-label>Amount (₹)</mat-label>
            <input matInput type="number" min="0.01" step="0.01" formControlName="amount" inputmode="decimal" />
            @if (form.controls.amount.invalid && form.controls.amount.touched) { <mat-error>Enter an amount above zero.</mat-error> }
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Method</mat-label>
            <mat-select formControlName="method">
              @for (m of methods; track m) { <mat-option [value]="m">{{ human(m) }}</mat-option> }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Received on (IST)</mat-label>
            <input matInput type="datetime-local" formControlName="receivedAt" />
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Reference (optional)</mat-label>
            <input matInput formControlName="reference" maxlength="100" placeholder="Receipt or UTR number" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="span-2">
            <mat-label>Note (recorded in the audit log)</mat-label>
            <textarea matInput formControlName="note" rows="2" maxlength="500"></textarea>
            @if (form.controls.note.hasError('required')) { <mat-error>A note is required.</mat-error> }
          </mat-form-field>
        </div>
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid">Record collection</button>
      </mat-dialog-actions>
    </form>
  `,
})
export class ManualCollectionDialogComponent {
  readonly data = inject<string>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<ManualCollectionDialogComponent>);
  readonly methods = COLLECTION_METHODS;
  readonly form = inject(FormBuilder).nonNullable.group({
    amount: ['', [Validators.required, Validators.min(0.01)]],
    method: ['CASH', Validators.required],
    receivedAt: [nowIstInput(), Validators.required],
    reference: [''],
    note: ['', [Validators.required, Validators.maxLength(500)]],
  });

  human(code: string): string {
    return humanize(code);
  }

  submit(): void {
    const v = this.form.getRawValue();
    const amountPaise = rupeesToPaise(v.amount);
    if (this.form.invalid || !amountPaise) {
      this.form.controls.amount.setErrors({ min: true });
      return;
    }
    const body: ManualCollectionInput = {
      amountPaise,
      method: v.method,
      reference: v.reference.trim() || null,
      receivedAt: inputToIstLocal(v.receivedAt),
      note: v.note.trim(),
    };
    this.ref.close(body);
  }
}
