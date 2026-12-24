import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';

import { AdminApiService } from '../core/admin-api.service';
import { BookingCancelInput, BookingDetail, ChangePreview, ChangeResult } from '../core/admin.models';
import { PaisePipe, applyServerErrors } from '../core/format';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

/**
 * D9 cancellation of a whole booking or some participants (docs/05 §9). Preview first; the places and rooms are
 * released and any difference is only recorded. Closes with the result once applied.
 */
@Component({
  selector: 'app-cancel-booking-dialog',
  standalone: true,
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatInputModule, MatRadioModule, PaisePipe, BusyLabelComponent],
  template: `
    <h2 mat-dialog-title>Cancel {{ whole ? 'booking' : 'participants' }} {{ data.reference }}</h2>
    <mat-dialog-content>
      <mat-radio-group [(ngModel)]="whole" (change)="reset()" class="cx-choice" aria-label="What to cancel">
        <mat-radio-button [value]="true">The whole booking</mat-radio-button>
        <mat-radio-button [value]="false" [disabled]="active.length < 2">Some participants</mat-radio-button>
      </mat-radio-group>
      @if (!whole) {
        <div class="cx-people">
          @for (p of active; track p.id) {
            <mat-checkbox [checked]="picked.has(p.id)" (change)="pick(p.id)">{{ p.fullName }}</mat-checkbox>
          }
        </div>
      }
      <mat-form-field appearance="outline" class="be-wide">
        <mat-label>Reason (recorded in the audit log)</mat-label>
        <textarea matInput [(ngModel)]="reason" rows="2" maxlength="1000"></textarea>
      </mat-form-field>

      @if (preview(); as p) {
        <dl class="bd-dl bd-dl--money">
          <dt>Previous total</dt><dd>{{ p.previousPayable | paise }}</dd>
          <dt>Revised total</dt><dd>{{ p.revisedPayable | paise }}</dd>
          <dt class="dash-total">Difference</dt>
          <dd class="dash-total">@if (p.difference < 0) { {{ -p.difference | paise }} to refund } @else { No difference }</dd>
        </dl>
        <ul class="be-list">@for (c of p.changes; track $index) { <li>{{ c }}</li> }</ul>
        @if (p.roomsReleased.length) {
          <p class="muted">Rooms released:</p>
          <ul class="be-list">@for (r of p.roomsReleased; track $index) { <li>{{ r }}</li> }</ul>
        }
        <p class="muted bd-note">Any refund is only recorded. Make it outside the app, then record it on the booking.</p>
      }
      @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>Keep booking</button>
      @if (!preview()) {
        <button mat-stroked-button type="button" (click)="runPreview()" [disabled]="busy() || (!whole && !picked.size)"><app-busy [busy]="busy()" busyText="Calculating…">Preview</app-busy></button>
      } @else {
        <button mat-flat-button color="warn" type="button" (click)="apply()" [disabled]="busy() || !reason.trim()">
          <app-busy [busy]="busy()" busyText="Cancelling…">{{ whole ? 'Cancel booking' : 'Cancel ' + picked.size + (picked.size === 1 ? ' participant' : ' participants') }}</app-busy>
        </button>
      }
    </mat-dialog-actions>
  `,
})
export class CancelBookingDialogComponent {
  readonly data = inject<BookingDetail>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<CancelBookingDialogComponent, ChangeResult>);
  private readonly api = inject(AdminApiService);

  readonly active = this.data.participants.filter((p) => p.status === 'ACTIVE');
  whole = true;
  reason = '';
  readonly picked = new Set<number>();
  readonly preview = signal<ChangePreview | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  pick(id: number): void {
    if (this.picked.has(id)) {
      this.picked.delete(id);
    } else {
      this.picked.add(id);
    }
    this.reset();
  }

  reset(): void {
    this.preview.set(null);
    this.error.set(null);
  }

  private body(): BookingCancelInput {
    return { version: this.data.version, reason: this.reason.trim(), participantIds: this.whole ? [] : [...this.picked] };
  }

  runPreview(): void {
    this.busy.set(true);
    this.api.previewCancellation(this.data.reference, this.body()).subscribe({
      next: (p) => {
        this.busy.set(false);
        this.preview.set(p);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  apply(): void {
    this.busy.set(true);
    this.api.cancelBooking(this.data.reference, this.body()).subscribe({
      next: (r) => this.ref.close(r),
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }
}
