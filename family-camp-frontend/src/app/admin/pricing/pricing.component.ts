import { Component, OnInit, inject, signal } from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';

import { AdminApiService } from '../core/admin-api.service';
import { Pricing, PricingDraftUpdate } from '../core/admin.models';
import { IstPipe, PaisePipe, applyServerErrors, formatPaise, paiseToRupees, rupeesToPaise, serverError } from '../core/format';
import { ReasonDialogComponent, ReasonDialogData } from '../core/reason-dialog.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { WorkStatusComponent } from '../../core/ui/work-status.component';
import { actionError } from '../core/error-view';

function rupees(control: AbstractControl): ValidationErrors | null {
  return rupeesToPaise(control.value) === null ? { rupees: true } : null;
}

const FIELDS = [
  ['adultRegistrationFeePaise', 'Adult registration fee'],
  ['childRegistrationFeePaise', 'Child registration fee'],
  ['bedGrossPerNightPaise', 'Bed gross rate per night'],
  ['bedSubsidyPerNightPaise', 'Bed MGH subsidy per night'],
  ['matGrossPerNightPaise', 'Mat gross rate per night'],
  ['matSubsidyPerNightPaise', 'Mat MGH subsidy per night'],
] as const;
type PriceField = (typeof FIELDS)[number][0];

/**
 * Pre-launch prices and the permanent publish-lock. Amounts are typed in rupees and sent as paise;
 * net values shown come from the backend.
 */
@Component({
  selector: 'app-pricing',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatDialogModule,
    MatProgressBarModule,
    MatSnackBarModule,
    PaisePipe,
    IstPipe,
    SkeletonComponent,
    StatePanelComponent,
    BusyLabelComponent,
    WorkStatusComponent,
  ],
  template: `
    <h1 class="page-title">Pricing</h1>
@if (loading() && !(pricing())) {
      <app-skeleton kind="form" [rows]="6" label="Loading prices…" />
    } @else if (loading()) {
      <mat-progress-bar mode="indeterminate" aria-label="Loading prices…" />
    }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    <app-work-status [label]="locking() ? 'Publishing and locking prices…' : null" />
    @if (error()) {
      <p class="form-error" role="alert">{{ error() }}</p>
    }
    @if (pricing(); as p) {
      <mat-card class="section-card">
        <mat-card-content>
          <p class="status-line">
            <span class="state-badge" [attr.data-state]="p.locked ? 'LOCKED' : 'DRAFT'" data-testid="pricing-status">
              {{ p.locked ? 'Locked' : 'Draft' }}
            </span>
            <span class="muted">Version {{ p.versionLabel }} · Child = age 0–{{ p.childMaxAge }}</span>
          </p>
          @if (p.locked) {
            <p class="notice">Prices were published and locked on {{ p.lockedAt | ist }}. They cannot be changed.</p>
          } @else {
            <p class="notice">Prices can be edited until they are published. Publishing locks them permanently.</p>
          }
          <div class="table-scroll">
            <table class="data-table" data-testid="price-table">
              <thead>
                <tr><th>Item</th><th>Gross</th><th>MGH subsidy</th><th>Payable</th></tr>
              </thead>
              <tbody>
                <tr><td>Adult registration</td><td>{{ p.adultRegistrationFeePaise | paise }}</td><td>—</td><td>{{ p.adultRegistrationFeePaise | paise }}</td></tr>
                <tr><td>Child registration</td><td>{{ p.childRegistrationFeePaise | paise }}</td><td>—</td><td>{{ p.childRegistrationFeePaise | paise }}</td></tr>
                <tr><td>Bed, per night</td><td>{{ p.bedGrossPerNightPaise | paise }}</td><td>{{ p.bedSubsidyPerNightPaise | paise }}</td><td>{{ p.bedNetPerNightPaise | paise }}</td></tr>
                <tr><td>Mat, per night</td><td>{{ p.matGrossPerNightPaise | paise }}</td><td>{{ p.matSubsidyPerNightPaise | paise }}</td><td>{{ p.matNetPerNightPaise | paise }}</td></tr>
              </tbody>
            </table>
          </div>
        </mat-card-content>
        @if (!p.locked) {
          <mat-card-actions align="end">
            <button mat-flat-button color="warn" type="button" (click)="publishLock()" [disabled]="busy() || form.dirty" data-testid="lock">
              <app-busy [busy]="locking()" busyText="Publishing…">Publish and lock prices</app-busy>
            </button>
          </mat-card-actions>
          @if (form.dirty) {
            <p class="muted card-footnote">Save or reset your edits before publishing.</p>
          }
        }
      </mat-card>

      @if (!p.locked) {
        <mat-card class="section-card">
          <mat-card-header><mat-card-title>Edit draft prices (₹)</mat-card-title></mat-card-header>
          <form [formGroup]="form" (ngSubmit)="save()" data-testid="draft-form">
            <mat-card-content class="form-grid">
              @for (f of fields; track f[0]) {
                <mat-form-field appearance="outline">
                  <mat-label>{{ f[1] }}</mat-label>
                  <span matTextPrefix>₹&nbsp;</span>
                  <input matInput [formControlName]="f[0]" inputmode="decimal" />
                  @if (form.get(f[0])?.hasError('rupees')) {
                    <mat-error>Enter an amount of 0 or more with at most 2 decimals.</mat-error>
                  }
                  @if (err(f[0])) {
                    <mat-error>{{ err(f[0]) }}</mat-error>
                  }
                </mat-form-field>
              }
            </mat-card-content>
            <mat-card-actions align="end">
              <button mat-button type="button" (click)="reset()" [disabled]="busy() || form.pristine">Reset</button>
              <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || form.pristine || busy()">
                <app-busy [busy]="busy() && !locking()" busyText="Saving…">Save draft</app-busy>
              </button>
            </mat-card-actions>
          </form>
        </mat-card>
      }
    }
  `,
})
export class PricingComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly fb = inject(FormBuilder);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly fields = FIELDS;
  readonly pricing = signal<Pricing | null>(null);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  readonly form = this.fb.nonNullable.group({
    adultRegistrationFeePaise: ['', [Validators.required, rupees]],
    childRegistrationFeePaise: ['', [Validators.required, rupees]],
    bedGrossPerNightPaise: ['', [Validators.required, rupees]],
    bedSubsidyPerNightPaise: ['', [Validators.required, rupees]],
    matGrossPerNightPaise: ['', [Validators.required, rupees]],
    matSubsidyPerNightPaise: ['', [Validators.required, rupees]],
  });

  readonly loadError = signal<ErrorView | null>(null);
  readonly locking = signal(false);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getPricing().subscribe({
      next: (p) => this.apply(p),
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(e, 'Prices'));
      },
    });
  }

  save(): void {
    const p = this.pricing();
    if (!p || this.form.invalid || this.busy()) {
      return;
    }
    const raw: Record<PriceField, string> = this.form.getRawValue();
    const body = { version: p.version } as PricingDraftUpdate;
    for (const [name] of FIELDS) {
      body[name] = rupeesToPaise(raw[name]) as number;
    }
    this.busy.set(true);
    this.error.set(null);
    this.api.updatePricingDraft(body).subscribe({
      next: (updated) => {
        this.busy.set(false);
        this.apply(updated);
        this.snack.open('Draft prices saved.', 'OK', { duration: 3000 });
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(this.form, e));
      },
    });
  }

  reset(): void {
    const p = this.pricing();
    if (p) {
      this.apply(p);
    }
  }

  publishLock(): void {
    const p = this.pricing();
    if (!p) {
      return;
    }
    const summary =
      `Adult ${formatPaise(p.adultRegistrationFeePaise)}, child ${formatPaise(p.childRegistrationFeePaise)}; ` +
      `bed ${formatPaise(p.bedGrossPerNightPaise)} − ${formatPaise(p.bedSubsidyPerNightPaise)} = ${formatPaise(p.bedNetPerNightPaise)}/night; ` +
      `mat ${formatPaise(p.matGrossPerNightPaise)} − ${formatPaise(p.matSubsidyPerNightPaise)} = ${formatPaise(p.matNetPerNightPaise)}/night.`;
    this.dialog
      .open<ReasonDialogComponent, ReasonDialogData, string>(ReasonDialogComponent, {
        width: '520px',
        maxWidth: '95vw',
        data: {
          title: 'Publish and lock prices',
          message: `${summary} After publishing, prices can never be edited.`,
          confirmLabel: 'Publish and lock',
          requireReason: false,
          acknowledgement: 'I have reviewed these prices and understand the lock is permanent.',
          destructive: true,
        },
      })
      .afterClosed()
      .subscribe((result) => {
        if (result === undefined) {
          return;
        }
        this.busy.set(true);
        this.locking.set(true);
        this.error.set(null);
        this.api.publishAndLockPricing(p.version).subscribe({
          next: (locked) => {
            this.busy.set(false);
            this.locking.set(false);
            this.apply(locked);
            this.snack.open('Prices published and locked.', 'OK', { duration: 4000 });
          },
          error: (e: unknown) => {
            this.busy.set(false);
            this.locking.set(false);
            this.error.set(`Prices were not locked. ${actionError(e)}`);
          },
        });
      });
  }

  err(field: string): string | null {
    return serverError(this.form.get(field));
  }

  private apply(p: Pricing): void {
    this.loading.set(false);
    this.pricing.set(p);
    const values = Object.fromEntries(FIELDS.map(([name]) => [name, String(paiseToRupees(p[name]))]));
    this.form.reset(values as Record<PriceField, string>);
    if (p.locked) {
      this.form.disable();
    }
  }
}
