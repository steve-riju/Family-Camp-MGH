import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { AdminApiService } from '../core/admin-api.service';
import { BookingFilters } from '../core/admin.models';
import { saveBlob } from '../core/labels';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';

export interface ExportDialogData {
  filters: BookingFilters;
  total: number;
}

/** Confirms an Excel export of the current filtered list; contact details are opt-in (docs/12 §6). */
@Component({
  selector: 'app-export-dialog',
  standalone: true,
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatCheckboxModule, MatIconModule, MatProgressBarModule, BusyLabelComponent, SlowNoticeComponent],
  template: `
    <h2 mat-dialog-title>Export to Excel</h2>
    <mat-dialog-content>
      <p>
        {{ data.total }} {{ data.total === 1 ? 'booking' : 'bookings' }} matching the current filters, with a sheet of
        bookings, a sheet of participants and a sheet describing the export.
      </p>
      <mat-checkbox [(ngModel)]="includeContact">Include full mobile numbers and email addresses</mat-checkbox>
      @if (includeContact) {
        <p class="export-warn"><mat-icon aria-hidden="true">shield</mat-icon>
          The file will contain personal contact details. Keep it secure and do not forward it.</p>
      } @else {
        <p class="muted">Mobile numbers are masked (last 4 digits). Every export is recorded in the audit log.</p>
      }
      @if (busy()) { <mat-progress-bar mode="indeterminate" aria-label="Exporting…" /> }
      <app-slow-notice [active]="busy()">Still preparing the file. Large exports can take up to a minute.</app-slow-notice>
      @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close [disabled]="busy()">Cancel</button>
      <button mat-flat-button color="primary" type="button" (click)="download()" [disabled]="busy() || !data.total">
        <app-busy [busy]="busy()" busyText="Exporting…"><mat-icon>download</mat-icon> Download .xlsx</app-busy>
      </button>
    </mat-dialog-actions>
  `,
})
export class ExportDialogComponent {
  readonly data = inject<ExportDialogData>(MAT_DIALOG_DATA);
  private readonly api = inject(AdminApiService);
  private readonly ref = inject(MatDialogRef<ExportDialogComponent>);

  includeContact = false;
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  download(): void {
    this.busy.set(true);
    this.error.set(null);
    this.api.exportBookings(this.data.filters, this.includeContact).subscribe({
      next: (res) => {
        saveBlob(res.body as Blob, res.headers.get('Content-Disposition'), 'family-camp-bookings.xlsx');
        this.ref.close(true);
      },
      error: () => {
        this.busy.set(false);
        this.error.set('The export could not be created. Narrow the filters or try again.');
      },
    });
  }
}
