import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormArray, FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router, RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { BookingDetail, BookingEditInput, ChangePreview, ParticipantEditInput } from '../core/admin.models';
import { PaisePipe, applyServerErrors, rupeesToPaise } from '../core/format';
import { dayMonth } from '../core/labels';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';

type Gender = 'MALE' | 'FEMALE';
type Stay = '' | 'BED' | 'MAT';

/**
 * D9 edit of a paid booking (docs/05 §7, docs/10 §4.2). The server previews previous, revised and difference;
 * saving needs a reason and the preview of exactly what is being saved. Nothing is charged or refunded here.
 */
@Component({
  selector: 'app-booking-edit',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatProgressBarModule, MatSelectModule, PaisePipe, SkeletonComponent, BusyLabelComponent, SlowNoticeComponent],
  template: `
    <a mat-button [routerLink]="['/admin/bookings', reference()]" class="bd-back"><mat-icon>arrow_back</mat-icon> {{ reference() }}</a>
    <h1 class="page-title">Edit booking {{ reference() }}</h1>
    @if (loading()) { <app-skeleton kind="form" [rows]="5" label="Loading the booking…" /> }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (ready()) {
      <p class="notice">This booking is paid. Any price difference is only recorded, to collect or refund by hand later.
        Nothing is charged or refunded automatically. To remove someone, use <strong>Cancel</strong> on the booking page.</p>

      <form [formGroup]="form" (ngSubmit)="preview()">
        <section class="dash-card">
          <h2 class="dash-h">Contact</h2>
          @if (!changeContact()) {
            <p class="muted">Contact details stay as they are.</p>
            <button mat-stroked-button type="button" (click)="editContact()" [disabled]="revealing()">
              <mat-icon>edit</mat-icon> Change contact details
            </button>
            <p class="muted bd-note">Shows the full contact details, which is recorded in the audit log.</p>
          } @else {
            <div class="form-grid" formGroupName="contact">
              <mat-form-field appearance="outline">
                <mat-label>Mobile</mat-label>
                <input matInput formControlName="primaryMobile" inputmode="tel" maxlength="20" />
              </mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>Alternative mobile (optional)</mat-label>
                <input matInput formControlName="additionalMobile" inputmode="tel" maxlength="20" />
              </mat-form-field>
              <mat-form-field appearance="outline" class="span-2">
                <mat-label>Email (optional)</mat-label>
                <input matInput formControlName="email" type="email" maxlength="254" />
              </mat-form-field>
            </div>
          }
        </section>

        <section class="dash-card">
          <div class="bd-section-head">
            <h2 class="dash-h">Participants ({{ people.length }})</h2>
            <button mat-stroked-button type="button" (click)="addPerson()"><mat-icon>person_add</mat-icon> Add participant</button>
          </div>
          <ol class="be-people" formArrayName="people">
            @for (g of people.controls; track g; let i = $index) {
              <li [formGroupName]="i">
                <div class="be-person__head">
                  <strong>{{ g.value.fullName || 'New participant' }}</strong>
                  @if (g.value.participantId === null) {
                    <span class="chip chip--ok">New</span>
                    <button mat-icon-button type="button" (click)="removePerson(i)" aria-label="Remove new participant"><mat-icon>close</mat-icon></button>
                  }
                </div>
                <div class="form-grid">
                  <mat-form-field appearance="outline" class="span-2">
                    <mat-label>Full name</mat-label>
                    <input matInput formControlName="fullName" maxlength="100" />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Age</mat-label>
                    <input matInput type="number" min="0" max="120" formControlName="age" inputmode="numeric" />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Gender</mat-label>
                    <mat-select formControlName="gender">
                      <mat-option value="MALE">Male</mat-option>
                      <mat-option value="FEMALE">Female</mat-option>
                    </mat-select>
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Church</mat-label>
                    <input matInput formControlName="churchName" maxlength="150" />
                  </mat-form-field>
                  <mat-form-field appearance="outline">
                    <mat-label>Place</mat-label>
                    <input matInput formControlName="place" maxlength="100" />
                  </mat-form-field>
                </div>
                <fieldset class="be-days">
                  <legend>Attending</legend>
                  @for (d of campDates(); track d) {
                    <mat-checkbox [checked]="has(g, 'attendanceDates', d)" (change)="toggle(g, 'attendanceDates', d)">{{ day(d) }}</mat-checkbox>
                  }
                </fieldset>
                <div class="form-grid">
                  <mat-form-field appearance="outline">
                    <mat-label>Accommodation</mat-label>
                    <mat-select formControlName="stay" (selectionChange)="stayChanged(g)">
                      <mat-option value="">None</mat-option>
                      <mat-option value="BED">Bed, family room</mat-option>
                      <mat-option value="MAT">Floor mat, dormitory</mat-option>
                    </mat-select>
                  </mat-form-field>
                  @if (g.value.stay === 'MAT') {
                    <mat-form-field appearance="outline">
                      <mat-label>Dormitory</mat-label>
                      <mat-select formControlName="matDormitory">
                        <mat-option value="MALE">Men's dormitory</mat-option>
                        <mat-option value="FEMALE">Women's dormitory</mat-option>
                      </mat-select>
                    </mat-form-field>
                  }
                </div>
                @if (g.value.stay) {
                  <fieldset class="be-days">
                    <legend>Nights</legend>
                    @for (n of nights(); track n) {
                      <mat-checkbox [checked]="has(g, 'accommodationNights', n)" (change)="toggle(g, 'accommodationNights', n)">Night of {{ day(n) }}</mat-checkbox>
                    }
                  </fieldset>
                  <mat-form-field appearance="outline" class="be-wide">
                    <mat-label>Accommodation preference (optional)</mat-label>
                    <input matInput formControlName="accommodationPreference" maxlength="500" />
                  </mat-form-field>
                }
              </li>
            }
          </ol>
        </section>

        <section class="dash-card">
          <h2 class="dash-h">Subsidy and gift</h2>
          <mat-checkbox formControlName="subsidyOptOut">Pay the full accommodation amount (no MGH subsidy)</mat-checkbox>
          <p class="muted bd-note">One choice for the whole booking. It applies only to participants with accommodation.</p>
          <mat-form-field appearance="outline">
            <mat-label>Gift offering (₹)</mat-label>
            <input matInput formControlName="gift" inputmode="decimal" maxlength="12" />
            <mat-hint>0 for none. Never refunded, even if the booking is cancelled.</mat-hint>
            @if (form.controls.gift.invalid) { <mat-error>Enter rupees with up to 2 decimals, for example 500 or 250.50.</mat-error> }
          </mat-form-field>
        </section>

        <section class="dash-card">
          <h2 class="dash-h">Reason</h2>
          <mat-form-field appearance="outline" class="be-wide">
            <mat-label>Why is this booking being changed? (recorded in the audit log)</mat-label>
            <textarea matInput formControlName="reason" rows="2" maxlength="1000"></textarea>
          </mat-form-field>
          <div class="bd-actions">
            <button mat-stroked-button type="submit" [disabled]="busy()">
              <app-busy [busy]="busy() && action() === 'preview'" busyText="Calculating…"><mat-icon>preview</mat-icon> Preview changes</app-busy>
            </button>
            <button mat-flat-button color="primary" type="button" (click)="save()" [disabled]="!canSave()">
              <app-busy [busy]="busy() && action() === 'save'" busyText="Saving…">Save changes</app-busy>
            </button>
          </div>
          <app-slow-notice [active]="busy() && action() === 'save'">Still saving… please keep this page open. Saving again is safe: a booking that changed meanwhile is refused, never changed twice.</app-slow-notice>
          @if (previewStale()) { <p class="muted bd-note">The form changed after the preview. Preview again before saving.</p> }
        </section>
      </form>

      @if (result(); as p) {
        <section class="dash-card be-preview" aria-live="polite">
          <h2 class="dash-h">Preview</h2>
          <dl class="bd-dl bd-dl--money">
            <dt>Previous total</dt><dd>{{ p.previousPayable | paise }}</dd>
            <dt>Revised total</dt><dd>{{ p.revisedPayable | paise }}</dd>
            <dt class="dash-total">Difference</dt>
            <dd class="dash-total" [class.bd-owed]="p.difference !== 0">
              @if (p.difference > 0) { {{ p.difference | paise }} to collect }
              @else if (p.difference < 0) { {{ -p.difference | paise }} to refund }
              @else { No difference }
            </dd>
          </dl>
          @if (p.changes.length) {
            <h3 class="be-h3">Changes</h3>
            <ul class="be-list">@for (c of p.changes; track $index) { <li>{{ c }}</li> }</ul>
          } @else { <p class="muted">Nothing has changed yet.</p> }
          @if (p.roomsReleased.length) {
            <h3 class="be-h3">Rooms that will be released</h3>
            <ul class="be-list">@for (r of p.roomsReleased; track $index) { <li>{{ r }}</li> }</ul>
          }
          @if (p.unavailable.length) {
            <div class="notice notice--final" role="alert"><strong>Not enough places.</strong> Change these before saving:
              <ul class="be-list">@for (u of p.unavailable; track $index) { <li>{{ u }}</li> }</ul></div>
          }
        </section>
      }
    }
  `,
})
export class BookingEditComponent implements OnInit {
  readonly reference = input.required<string>();
  private readonly api = inject(AdminApiService);
  private readonly fb = inject(FormBuilder);
  private readonly router = inject(Router);
  private readonly snack = inject(MatSnackBar);

  readonly loading = signal(true);
  readonly busy = signal(false);
  /** Which request is running, so only its button shows progress. */
  readonly action = signal<'preview' | 'save' | null>(null);
  readonly revealing = signal(false);
  readonly error = signal<string | null>(null);
  readonly campDates = signal<string[]>([]);
  readonly nights = signal<string[]>([]);
  readonly changeContact = signal(false);
  readonly result = signal<ChangePreview | null>(null);
  /** The request body the current preview was made for. */
  private readonly previewed = signal<string | null>(null);
  private readonly formValue = signal(0);
  private booking: BookingDetail | null = null;

  readonly form = this.fb.nonNullable.group({
    contact: this.fb.nonNullable.group({ primaryMobile: [''], additionalMobile: [''], email: [''] }),
    people: this.fb.array<FormGroup>([]),
    subsidyOptOut: [false],
    gift: ['0', [Validators.required, Validators.pattern(/^\s*\d{1,8}(\.\d{1,2})?\s*$/)]],
    reason: ['', [Validators.maxLength(1000)]],
  });

  readonly ready = signal(false);
  readonly previewStale = computed(() => {
    this.formValue();
    return this.previewed() !== null && this.previewed() !== JSON.stringify(this.body());
  });
  readonly canSave = computed(() => {
    this.formValue();
    const p = this.result();
    return !this.busy() && !!p && p.canApply && this.previewed() === JSON.stringify(this.body())
      && this.form.controls.reason.value.trim().length > 0;
  });

  get people(): FormArray<FormGroup> {
    return this.form.controls.people;
  }

  ngOnInit(): void {
    this.form.valueChanges.subscribe(() => this.formValue.update((n) => n + 1));
    forkJoin({ booking: this.api.getBooking(this.reference()), settings: this.api.getSettings() }).subscribe({
      next: ({ booking, settings }) => {
        this.loading.set(false);
        if (booking.bookingStatus !== 'CONFIRMED') {
          this.error.set('Only paid, confirmed bookings can be edited.');
          return;
        }
        this.booking = booking;
        this.form.patchValue({ subsidyOptOut: booking.totals.subsidyOptOut, gift: String(booking.totals.gift / 100) });
        this.campDates.set(settings.campDates);
        this.nights.set(settings.accommodationNights);
        for (const p of booking.participants.filter((x) => x.status === 'ACTIVE')) {
          const live = p.nights.filter((n) => n.status !== 'CANCELLED').map((n) => n.night).sort();
          this.people.push(this.person({
            participantId: p.id, fullName: p.fullName, age: p.age, gender: p.gender, churchName: p.churchName, place: p.place,
            attendanceDates: [...p.attendanceDates], accommodationType: live.length ? p.accommodationType : null,
            matDormitory: p.matDormitory, accommodationNights: live, accommodationPreference: p.accommodationPreference,
          }));
        }
        this.ready.set(true);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  private person(p: ParticipantEditInput): FormGroup {
    return this.fb.nonNullable.group({
      participantId: [p.participantId as number | null],
      fullName: [p.fullName, [Validators.required, Validators.maxLength(100)]],
      age: [p.age as number | null, [Validators.required, Validators.min(0), Validators.max(120)]],
      gender: [p.gender as Gender | null, Validators.required],
      churchName: [p.churchName, [Validators.required, Validators.maxLength(150)]],
      place: [p.place, [Validators.required, Validators.maxLength(100)]],
      attendanceDates: [p.attendanceDates],
      stay: [(p.accommodationType ?? '') as Stay],
      matDormitory: [p.matDormitory as Gender | null],
      accommodationNights: [p.accommodationNights],
      accommodationPreference: [p.accommodationPreference ?? ''],
    });
  }

  addPerson(): void {
    this.people.push(this.person({
      participantId: null, fullName: '', age: null as unknown as number, gender: null as unknown as Gender, churchName: '',
      place: '', attendanceDates: [...this.campDates()], accommodationType: null, matDormitory: null,
      accommodationNights: [], accommodationPreference: null,
    }));
  }

  removePerson(i: number): void {
    this.people.removeAt(i);
  }

  editContact(): void {
    this.revealing.set(true);
    this.api.revealContact(this.reference()).subscribe({
      next: (c) => {
        this.form.controls.contact.setValue({
          primaryMobile: c.primaryMobile, additionalMobile: c.additionalMobile ?? '', email: c.email ?? '',
        });
        this.changeContact.set(true);
        this.formValue.update((n) => n + 1);
      },
      error: (e: unknown) => {
        this.revealing.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  has(g: FormGroup, key: 'attendanceDates' | 'accommodationNights', d: string): boolean {
    return (g.get(key)!.value as string[]).includes(d);
  }

  toggle(g: FormGroup, key: 'attendanceDates' | 'accommodationNights', d: string): void {
    const list = g.get(key)!.value as string[];
    g.get(key)!.setValue(list.includes(d) ? list.filter((x) => x !== d) : [...list, d].sort());
  }

  /** Defaults when accommodation is first chosen: every night, own-gender dormitory (A3). */
  stayChanged(g: FormGroup): void {
    const v = g.getRawValue();
    if (v.stay && !(v.accommodationNights as string[]).length) {
      g.patchValue({ accommodationNights: [...this.nights()] });
    }
    if (v.stay === 'MAT' && !v.matDormitory) {
      g.patchValue({ matDormitory: v.gender });
    }
  }

  body(): BookingEditInput {
    const contact = this.form.controls.contact.getRawValue();
    return {
      version: this.booking?.version ?? 0,
      reason: this.form.controls.reason.value.trim(),
      primaryMobile: this.changeContact() ? contact.primaryMobile.trim() : null,
      additionalMobile: this.changeContact() ? contact.additionalMobile.trim() || null : null,
      email: this.changeContact() ? contact.email.trim() || null : null,
      subsidyOptOut: this.form.controls.subsidyOptOut.value,
      giftPaise: rupeesToPaise(this.form.controls.gift.value) ?? -1,
      participants: this.people.controls.map((g) => {
        const v = g.getRawValue();
        const stay = v.stay as Stay;
        return {
          participantId: v.participantId,
          fullName: (v.fullName as string).trim(),
          age: Number(v.age),
          gender: v.gender,
          churchName: (v.churchName as string).trim(),
          place: (v.place as string).trim(),
          attendanceDates: v.attendanceDates,
          accommodationType: stay || null,
          matDormitory: stay === 'MAT' ? v.matDormitory : null,
          accommodationNights: stay ? v.accommodationNights : [],
          accommodationPreference: stay ? (v.accommodationPreference as string).trim() || null : null,
        };
      }),
    };
  }

  preview(): void {
    this.form.markAllAsTouched();
    if (this.people.invalid || this.form.controls.gift.invalid) {
      this.error.set('Check the highlighted fields.');
      return;
    }
    const body = this.body();
    this.busy.set(true);
    this.action.set('preview');
    this.error.set(null);
    this.api.previewBookingEdit(this.reference(), body).subscribe({
      next: (p) => {
        this.busy.set(false);
        this.result.set(p);
        this.previewed.set(JSON.stringify(body));
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.result.set(null);
        this.previewed.set(null);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  save(): void {
    if (!this.canSave()) {
      return;
    }
    this.busy.set(true);
    this.action.set('save');
    this.api.editBooking(this.reference(), this.body()).subscribe({
      next: (r) => {
        const d = r.difference;
        this.snack.open(d === 0 ? 'Booking updated.' : `Booking updated. Difference recorded: ${d > 0 ? 'to collect' : 'to refund'}.`,
          'OK', { duration: 5000 });
        void this.router.navigate(['/admin/bookings', this.reference()]);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  day(iso: string): string {
    return dayMonth(iso);
  }
}
