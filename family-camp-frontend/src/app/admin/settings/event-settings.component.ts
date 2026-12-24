import { Component, OnInit, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';

import { AdminApiService } from '../core/admin-api.service';
import { CampSettings } from '../core/admin.models';
import { IstPipe, applyServerErrors, serverError } from '../core/format';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

@Component({
  selector: 'app-event-settings',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatProgressBarModule,
    MatSnackBarModule,
    IstPipe,
    SkeletonComponent,
    StatePanelComponent,
    BusyLabelComponent,
  ],
  template: `
    <h1 class="page-title">Event settings</h1>
@if (loading() && !(settings())) {
      <app-skeleton kind="form" [rows]="5" label="Loading event settings…" />
    } @else if (loading()) {
      <mat-progress-bar mode="indeterminate" aria-label="Loading event settings…" />
    }
    @if (loadFailure(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (settings(); as s) {
      <mat-card class="section-card">
        <mat-card-content>
          <dl class="facts">
            <div><dt>Camp dates</dt><dd>{{ s.campDates.join(', ') }}</dd></div>
            <div><dt>Accommodation nights</dt><dd>{{ s.accommodationNights.join(', ') }}</dd></div>
            <div><dt>Time zone</dt><dd>{{ s.businessZone }} (IST)</dd></div>
            <div><dt>Last updated</dt><dd>{{ s.updatedAt | ist }}</dd></div>
          </dl>
        </mat-card-content>
      </mat-card>

      <mat-card class="section-card">
        <form [formGroup]="form" (ngSubmit)="save()">
          <mat-card-content class="form-grid">
            <mat-form-field appearance="outline">
              <mat-label>Event name</mat-label>
              <input matInput formControlName="eventName" maxlength="100" />
              @if (form.controls.eventName.hasError('required')) {
                <mat-error>Event name is required.</mat-error>
              }
              @if (err('eventName')) {
                <mat-error>{{ err('eventName') }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Public help phone</mat-label>
              <input matInput formControlName="publicHelpPhone" maxlength="20" inputmode="tel" />
              @if (err('publicHelpPhone')) {
                <mat-error>{{ err('publicHelpPhone') }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Public help email</mat-label>
              <input matInput formControlName="publicHelpEmail" maxlength="254" type="email" />
              @if (form.controls.publicHelpEmail.hasError('email')) {
                <mat-error>Enter a valid email address.</mat-error>
              }
              @if (err('publicHelpEmail')) {
                <mat-error>{{ err('publicHelpEmail') }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Terms version</mat-label>
              <input matInput formControlName="termsVersion" maxlength="32" />
              <mat-hint>Version of the terms registrants must accept. Required: public bookings are refused while this is empty.</mat-hint>
            </mat-form-field>
            @if (saveError()) {
              <p class="form-error" role="alert">{{ saveError() }}</p>
            }
          </mat-card-content>
          <mat-card-actions align="end">
            <button mat-button type="button" (click)="load()" [disabled]="saving()">Reset</button>
            <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || form.pristine || saving()">
              <app-busy [busy]="saving()" busyText="Saving…">Save</app-busy>
            </button>
          </mat-card-actions>
        </form>
      </mat-card>
    }
  `,
})
export class EventSettingsComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly fb = inject(FormBuilder);
  private readonly snack = inject(MatSnackBar);

  readonly settings = signal<CampSettings | null>(null);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly loadFailure = signal<ErrorView | null>(null);
  readonly saveError = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    eventName: ['', [Validators.required, Validators.maxLength(100)]],
    publicHelpPhone: ['', [Validators.maxLength(20)]],
    publicHelpEmail: ['', [Validators.email, Validators.maxLength(254)]],
    termsVersion: ['', [Validators.maxLength(32)]],
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadFailure.set(null);
    this.saveError.set(null);
    this.api.getSettings().subscribe({
      next: (s) => this.apply(s),
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadFailure.set(errorView(e, 'Event settings'));
      },
    });
  }

  save(): void {
    const s = this.settings();
    if (!s || this.form.invalid) {
      return;
    }
    this.saving.set(true);
    this.saveError.set(null);
    const v = this.form.getRawValue();
    this.api
      .updateEventSettings({
        eventName: v.eventName,
        publicHelpPhone: v.publicHelpPhone || null,
        publicHelpEmail: v.publicHelpEmail || null,
        termsVersion: v.termsVersion || null,
        version: s.version,
      })
      .subscribe({
        next: (updated) => {
          this.saving.set(false);
          this.apply(updated);
          this.snack.open('Event settings saved.', 'OK', { duration: 3000 });
        },
        error: (e: unknown) => {
          this.saving.set(false);
          this.saveError.set(applyServerErrors(this.form, e));
        },
      });
  }

  err(field: string): string | null {
    return serverError(this.form.get(field));
  }

  private apply(s: CampSettings): void {
    this.loading.set(false);
    this.settings.set(s);
    this.form.reset({
      eventName: s.eventName,
      publicHelpPhone: s.publicHelpPhone ?? '',
      publicHelpEmail: s.publicHelpEmail ?? '',
      termsVersion: s.termsVersion ?? '',
    });
  }
}
