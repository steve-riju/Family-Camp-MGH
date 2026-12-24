import { Component, OnInit, computed, inject, signal } from '@angular/core';
import {
  AbstractControl,
  FormArray,
  FormBuilder,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  ValidatorFn,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatExpansionModule } from '@angular/material/expansion';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';
import { MatStepperModule } from '@angular/material/stepper';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { LanguageService } from '../../core/i18n/language.service';
import { BookingDraftService } from '../core/booking-draft.service';
import { CampStore } from '../core/camp.store';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { LoadErrorComponent } from '../shell/load-error.component';
import { indianMobileValidator, normalizeIndianMobile } from '../core/indian-mobile';
import { CampDatePipe, nextDay } from '../core/public-format';
import { BookingRequest, Gender, ParticipantRequest } from '../core/public.models';

type ParticipantForm = FormGroup;

const mobilesMatch: ValidatorFn = (group: AbstractControl): ValidationErrors | null => {
  const a = normalizeIndianMobile(group.get('primaryMobile')?.value);
  const b = normalizeIndianMobile(group.get('confirmMobile')?.value);
  return a && b && a !== b ? { mobileMismatch: true } : null;
};

const atLeastOneChecked: ValidatorFn = (group: AbstractControl): ValidationErrors | null =>
  Object.values((group as FormGroup).controls).some((c) => c.value === true) ? null : { required: true };

/**
 * docs/03 §4 steps 1–4: booking contact, then one card per participant with attendance dates and optional
 * accommodation. Client checks only help the user; the backend validates everything again.
 */
@Component({
  selector: 'app-register',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatStepperModule, MatCardModule, MatFormFieldModule, MatInputModule,
    MatButtonModule, MatIconModule, MatRadioModule, MatCheckboxModule, MatExpansionModule,
    TranslateModule, CampDatePipe, SkeletonComponent, LoadErrorComponent],
  template: `
    <div class="page">
    @if (!camp() && campError()) {
      <app-load-error [messageKey]="campError()!" [retrying]="retryingCamp()" (retry)="loadCamp()" />
    } @else if (!camp()) {
      <app-skeleton kind="form" [rows]="4" [label]="'state.loadingCamp' | translate" />
    } @else if (!camp()!.registrationOpen) {
      <p class="notice">{{ 'home.closedNotice.' + camp()!.registrationStatus | translate }}</p>
      <a mat-button routerLink="/booking/lookup">{{ 'nav.lookup' | translate }}</a>
    } @else {
      <h1 class="page-title">{{ 'register.title' | translate }}</h1>
      <p class="page-lead">{{ 'home.multiParticipant' | translate }}</p>
      <form [formGroup]="form">
        <mat-stepper orientation="vertical" [linear]="true" #stepper>
          <mat-step [stepControl]="contactStep" [label]="'register.contactStep' | translate">
            <p class="notice">{{ 'register.noOtpNotice' | translate }}</p>
            <div class="form-grid">
              <mat-form-field appearance="outline">
                <mat-label>{{ 'register.primaryMobile' | translate }}</mat-label>
                <input matInput formControlName="primaryMobile" inputmode="tel" autocomplete="tel" maxlength="20" />
                <mat-hint>{{ 'register.mobileHint' | translate }}</mat-hint>
                <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
              </mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>{{ 'register.confirmMobile' | translate }}</mat-label>
                <input matInput formControlName="confirmMobile" inputmode="tel" autocomplete="off" maxlength="20" />
                <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
              </mat-form-field>
              @if (form.hasError('mobileMismatch') && form.get('confirmMobile')!.touched) {
                <p class="form-error" role="alert">{{ 'errors.MOBILE_MISMATCH' | translate }}</p>
              }
              <mat-form-field appearance="outline">
                <mat-label>{{ 'register.email' | translate }}</mat-label>
                <input matInput formControlName="email" type="email" inputmode="email" autocomplete="email" maxlength="254" />
                <mat-hint>{{ 'register.emailHint' | translate }}</mat-hint>
                <mat-error>{{ 'validation.email' | translate }}</mat-error>
              </mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>{{ 'register.additionalMobile' | translate }}</mat-label>
                <input matInput formControlName="additionalMobile" inputmode="tel" maxlength="20" />
                <mat-hint>{{ 'register.optional' | translate }}</mat-hint>
                <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
              </mat-form-field>
            </div>
            <div class="action-row">
              <button mat-flat-button color="primary" matStepperNext type="button" (click)="touchContact()">
                {{ 'common.next' | translate }}
              </button>
            </div>
          </mat-step>

          <mat-step [stepControl]="participants" [label]="'register.participantsStep' | translate">
            <p class="muted">{{ 'register.contactAttendsNote' | translate }}</p>
            <mat-checkbox formControlName="sameChurch" (change)="onSameChurchToggle($event.checked)">
              {{ 'register.sameChurch' | translate }}
            </mat-checkbox>
            <mat-accordion multi class="pub-participants">
              @for (p of participants.controls; track p; let i = $index) {
                <mat-expansion-panel [expanded]="expanded() === i" (opened)="expanded.set(i)" [formGroup]="asGroup(p)">
                  <mat-expansion-panel-header>
                    <mat-panel-title class="person-head">
                      <span class="avatar" aria-hidden="true">{{ initial(p, i) }}</span>
                      <span class="person-head__name">{{ p.get('fullName')!.value || ('register.participantN' | translate: { n: i + 1 }) }}</span>
                    </mat-panel-title>
                    <mat-panel-description>
                      @if (category(p); as cat) { <span class="chip">{{ 'category.' + cat | translate }}</span> }
                      @if (p.invalid && p.touched) { <mat-icon class="pub-warn" [attr.aria-label]="'validation.incomplete' | translate">error</mat-icon> }
                    </mat-panel-description>
                  </mat-expansion-panel-header>

                  <div class="form-grid">
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'participant.name' | translate }}</mat-label>
                      <input matInput formControlName="fullName" maxlength="100" autocomplete="off" />
                      <mat-error>{{ 'validation.required' | translate }}</mat-error>
                    </mat-form-field>
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'participant.age' | translate }}</mat-label>
                      <input matInput formControlName="age" type="number" inputmode="numeric" min="0" max="120" />
                      @if (category(p); as cat) { <mat-hint>{{ 'category.' + cat | translate }}</mat-hint> }
                      <mat-error>{{ 'validation.age' | translate }}</mat-error>
                    </mat-form-field>
                  </div>

                  <fieldset class="pub-fieldset">
                    <legend>{{ 'participant.gender' | translate }}</legend>
                    <mat-radio-group formControlName="gender" class="pub-radios">
                      <mat-radio-button value="MALE">{{ 'gender.MALE' | translate }}</mat-radio-button>
                      <mat-radio-button value="FEMALE">{{ 'gender.FEMALE' | translate }}</mat-radio-button>
                    </mat-radio-group>
                    @if (p.get('gender')!.invalid && p.get('gender')!.touched) {
                      <p class="form-error">{{ 'validation.required' | translate }}</p>
                    }
                  </fieldset>

                  <div class="form-grid">
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'participant.church' | translate }}</mat-label>
                      <input matInput formControlName="churchName" maxlength="150" />
                      <mat-error>{{ 'validation.required' | translate }}</mat-error>
                    </mat-form-field>
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'participant.place' | translate }}</mat-label>
                      <input matInput formControlName="place" maxlength="100" />
                      <mat-error>{{ 'validation.required' | translate }}</mat-error>
                    </mat-form-field>
                  </div>

                  <fieldset class="pub-fieldset" formGroupName="attendance">
                    <legend>{{ 'participant.attendance' | translate }}</legend>
                    @for (d of camp()!.eventDates; track d) {
                      <mat-checkbox [formControlName]="d">{{ d | campDate }}</mat-checkbox>
                    }
                    @if (p.get('attendance')!.invalid && p.touched) {
                      <p class="form-error">{{ 'validation.attendance' | translate }}</p>
                    }
                    <p class="muted">{{ 'participant.attendanceNote' | translate }}</p>
                  </fieldset>

                  <fieldset class="pub-fieldset">
                    <legend>{{ 'participant.needAccommodation' | translate }}</legend>
                    <mat-radio-group formControlName="needsAccommodation" class="pub-radios">
                      <mat-radio-button value="no">{{ 'common.no' | translate }}</mat-radio-button>
                      <mat-radio-button value="yes">{{ 'common.yes' | translate }}</mat-radio-button>
                    </mat-radio-group>
                    @if (p.get('needsAccommodation')!.invalid && p.touched) {
                      <p class="form-error">{{ 'validation.required' | translate }}</p>
                    }
                  </fieldset>

                  @if (p.get('needsAccommodation')!.value === 'yes') {
                    <fieldset class="pub-fieldset">
                      <legend>{{ 'participant.accommodationType' | translate }}</legend>
                      <mat-radio-group formControlName="accommodationType" class="pub-radios">
                        <mat-radio-button value="BED">{{ 'accommodation.type.BED' | translate }}</mat-radio-button>
                        <mat-radio-button value="MAT">{{ 'accommodation.type.MAT' | translate }}</mat-radio-button>
                      </mat-radio-group>
                      @if (p.hasError('accommodationType') && p.touched) {
                        <p class="form-error">{{ 'validation.required' | translate }}</p>
                      }
                      @if (p.get('accommodationType')!.value === 'BED') {
                        <p class="muted">{{ 'accommodation.bedNote' | translate }}</p>
                      }
                    </fieldset>

                    @if (p.get('accommodationType')!.value === 'MAT') {
                      <fieldset class="pub-fieldset">
                        <legend>{{ 'participant.dormitory' | translate }}</legend>
                        @if (category(p) === 'CHILD') {
                          <mat-radio-group formControlName="matDormitory" class="pub-radios">
                            <mat-radio-button value="MALE">{{ 'accommodation.dorm.MALE' | translate }}</mat-radio-button>
                            <mat-radio-button value="FEMALE">{{ 'accommodation.dorm.FEMALE' | translate }}</mat-radio-button>
                          </mat-radio-group>
                          <p class="muted">{{ 'accommodation.childDormNote' | translate }}</p>
                          @if (p.hasError('matDormitory') && p.touched) {
                            <p class="form-error">{{ 'validation.required' | translate }}</p>
                          }
                        } @else {
                          <p class="muted">{{ 'accommodation.adultDormNote' | translate }}</p>
                        }
                      </fieldset>
                    }

                    <fieldset class="pub-fieldset">
                      <legend>{{ 'participant.nights' | translate }}</legend>
                      <mat-radio-group formControlName="nightChoice" class="pub-radios pub-radios--stacked">
                        @if (camp()!.accommodationNights.length > 1) {
                          <mat-radio-button value="ALL">{{ 'accommodation.bothNights' | translate }}</mat-radio-button>
                        }
                        @for (n of camp()!.accommodationNights; track n) {
                          <mat-radio-button [value]="n">
                            {{ 'accommodation.nightLabel' | translate: { night: (n | campDate: 'dayMonth'), morning: (morningAfter(n) | campDate: 'dayMonth') } }}
                          </mat-radio-button>
                        }
                      </mat-radio-group>
                      @if (p.hasError('nightChoice') && p.touched) {
                        <p class="form-error">{{ 'validation.required' | translate }}</p>
                      }
                    </fieldset>

                    <mat-form-field appearance="outline" class="full-width">
                      <mat-label>{{ 'participant.preference' | translate }}</mat-label>
                      <textarea matInput formControlName="accommodationPreference" maxlength="500" rows="2"></textarea>
                      <mat-hint>{{ 'participant.preferenceHint' | translate }}</mat-hint>
                    </mat-form-field>
                    <p class="muted">{{ 'accommodation.allocationNote' | translate }}</p>
                  }

                  @if (participants.length > 1) {
                    <div class="action-row">
                      <button mat-button color="warn" type="button" (click)="removeParticipant(i)">
                        <mat-icon>delete</mat-icon> {{ 'register.removeParticipant' | translate }}
                      </button>
                    </div>
                  }
                </mat-expansion-panel>
              }
            </mat-accordion>

            <div class="action-row">
              <button mat-stroked-button type="button" class="add-person" (click)="addParticipant()">
                <mat-icon>person_add</mat-icon> {{ 'register.addParticipant' | translate }}
              </button>
            </div>
            @if (submitted() && form.invalid) {
              <p class="form-error" role="alert">{{ 'validation.fixErrors' | translate }}</p>
            }
            <div class="action-row">
              <button mat-button matStepperPrevious type="button">{{ 'common.back' | translate }}</button>
              <button mat-flat-button color="primary" type="button" (click)="review()">{{ 'register.review' | translate }}</button>
            </div>
          </mat-step>
        </mat-stepper>
      </form>
    }
    </div>
  `,
})
export class RegisterComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly router = inject(Router);
  private readonly draft = inject(BookingDraftService);
  private readonly campStore = inject(CampStore);
  private readonly language = inject(LanguageService);
  private readonly translate = inject(TranslateService);

  readonly camp = this.campStore.camp;
  /** Camp settings failed to load: without them the form cannot be shown (translation key). */
  readonly campError = this.campStore.error;
  readonly retryingCamp = signal(false);
  readonly expanded = signal(0);
  readonly submitted = signal(false);
  private readonly childMaxAge = computed(() => this.camp()?.childMaxAge ?? 12);

  readonly form = this.fb.group(
    {
      primaryMobile: ['', [Validators.required, indianMobileValidator]],
      confirmMobile: ['', [Validators.required, indianMobileValidator]],
      email: ['', [Validators.email, Validators.maxLength(254)]],
      additionalMobile: ['', [indianMobileValidator]],
      sameChurch: [false],
      participants: this.fb.array<ParticipantForm>([]),
    },
    { validators: mobilesMatch },
  );

  get participants(): FormArray<ParticipantForm> {
    return this.form.get('participants') as FormArray<ParticipantForm>;
  }

  /** Step 1 is valid when the four contact fields and the mobile match are valid. */
  get contactStep(): AbstractControl {
    return this.contactProxy;
  }

  private readonly contactProxy = this.fb.control('', () => {
    const f = this.form;
    if (!f) {
      return { invalid: true };
    }
    const fieldsValid = ['primaryMobile', 'confirmMobile', 'email', 'additionalMobile'].every((k) => f.get(k)!.valid);
    return fieldsValid && !f.hasError('mobileMismatch') ? null : { invalid: true };
  });

  ngOnInit(): void {
    this.form.valueChanges.subscribe(() => this.contactProxy.updateValueAndValidity({ emitEvent: false }));
    this.loadCamp();
  }

  loadCamp(): void {
    this.retryingCamp.set(!!this.campError());
    this.campStore.load().subscribe((camp) => {
      this.retryingCamp.set(false);
      if (camp) {
        this.restore(this.draft.request());
      }
    });
  }

  asGroup(c: AbstractControl): FormGroup {
    return c as FormGroup;
  }

  morningAfter(night: string): string {
    return nextDay(night);
  }

  /** First letter of the participant's name for the panel avatar, or their number before a name is typed. */
  initial(p: AbstractControl, index: number): string {
    const name = String(p.get('fullName')?.value ?? '').trim();
    return name ? [...name][0].toLocaleUpperCase() : String(index + 1);
  }

  category(p: AbstractControl): 'CHILD' | 'ADULT' | null {
    const age = p.get('age')!.value;
    if (age === null || age === '' || !Number.isInteger(Number(age)) || Number(age) < 0) {
      return null;
    }
    return Number(age) <= this.childMaxAge() ? 'CHILD' : 'ADULT';
  }

  touchContact(): void {
    ['primaryMobile', 'confirmMobile', 'email', 'additionalMobile'].forEach((k) => this.form.get(k)!.markAsTouched());
  }

  addParticipant(): void {
    const p = this.newParticipant();
    if (this.form.value.sameChurch && this.participants.length) {
      const first = this.participants.at(0).value;
      p.patchValue({ churchName: first.churchName, place: first.place });
    }
    this.participants.push(p);
    this.expanded.set(this.participants.length - 1);
  }

  removeParticipant(i: number): void {
    this.participants.removeAt(i);
    this.expanded.set(Math.max(0, i - 1));
  }

  /** docs/03 §4 step 2: copy the first participant's church and place; warn before replacing other values. */
  onSameChurchToggle(checked: boolean): void {
    if (!checked || this.participants.length < 2) {
      return;
    }
    const { churchName, place } = this.participants.at(0).value;
    const others = this.participants.controls.slice(1);
    const wouldOverwrite = others.some((p) => {
      const v = p.value;
      return (v.churchName && v.churchName !== churchName) || (v.place && v.place !== place);
    });
    if (wouldOverwrite && !confirm(this.translate.instant('register.sameChurchConfirm'))) {
      this.form.patchValue({ sameChurch: false });
      return;
    }
    others.forEach((p) => p.patchValue({ churchName, place }));
  }

  review(): void {
    this.submitted.set(true);
    this.form.markAllAsTouched();
    const invalid = this.participants.controls.findIndex((p) => p.invalid);
    if (invalid >= 0) {
      this.expanded.set(invalid);
    }
    if (this.form.invalid) {
      return;
    }
    this.draft.setRequest(this.toRequest());
    this.router.navigate(['/booking/review']);
  }

  toRequest(): BookingRequest {
    const v = this.form.getRawValue();
    const camp = this.camp()!;
    const participants: ParticipantRequest[] = this.participants.controls.map((p) => {
      const pv = p.getRawValue();
      const needs = pv.needsAccommodation === 'yes';
      const type = needs ? pv.accommodationType : null;
      const isChild = this.category(p) === 'CHILD';
      return {
        fullName: pv.fullName.trim(),
        age: Number(pv.age),
        gender: pv.gender as Gender,
        churchName: pv.churchName.trim(),
        place: pv.place.trim(),
        attendanceDates: camp.eventDates.filter((d) => pv.attendance[d]),
        accommodationType: type,
        // A3: an adult's dormitory is their own gender; a child chooses.
        matDormitory: type === 'MAT' ? (isChild ? pv.matDormitory : pv.gender) : null,
        accommodationNights: !needs ? [] : pv.nightChoice === 'ALL' ? [...camp.accommodationNights] : [pv.nightChoice],
        accommodationPreference: needs && pv.accommodationPreference?.trim() ? pv.accommodationPreference.trim() : null,
      };
    });
    return {
      primaryMobile: v.primaryMobile!.trim(),
      confirmMobile: v.confirmMobile!.trim(),
      additionalMobile: v.additionalMobile?.trim() || null,
      email: v.email?.trim() || null,
      preferredLanguage: this.language.current(),
      participants,
    };
  }

  private newParticipant(): ParticipantForm {
    const dates = this.camp()?.eventDates ?? [];
    const attendance = this.fb.group(Object.fromEntries(dates.map((d) => [d, false])), { validators: atLeastOneChecked });
    return this.fb.group(
      {
        fullName: ['', [Validators.required, Validators.maxLength(100), Validators.pattern(/\S/)]],
        age: [null as number | null, [Validators.required, Validators.min(0), Validators.max(120), Validators.pattern(/^\d+$/)]],
        gender: [null as Gender | null, Validators.required],
        churchName: ['', [Validators.required, Validators.maxLength(150), Validators.pattern(/\S/)]],
        place: ['', [Validators.required, Validators.maxLength(100), Validators.pattern(/\S/)]],
        attendance,
        needsAccommodation: [null as 'yes' | 'no' | null, Validators.required],
        accommodationType: [null as string | null],
        matDormitory: [null as Gender | null],
        nightChoice: [null as string | null],
        accommodationPreference: ['', Validators.maxLength(500)],
      },
      { validators: (g) => this.accommodationRules(g) },
    );
  }

  private accommodationRules(g: AbstractControl): ValidationErrors | null {
    if (g.get('needsAccommodation')?.value !== 'yes') {
      return null;
    }
    const errors: ValidationErrors = {};
    const type = g.get('accommodationType')?.value;
    if (!type) {
      errors['accommodationType'] = true;
    }
    if (!g.get('nightChoice')?.value) {
      errors['nightChoice'] = true;
    }
    if (type === 'MAT' && this.category(g) === 'CHILD' && !g.get('matDormitory')?.value) {
      errors['matDormitory'] = true;
    }
    return Object.keys(errors).length ? errors : null;
  }

  /** Re-fills the form from the draft when the user comes back from the review page. */
  private restore(req: BookingRequest | null): void {
    if (this.participants.length) {
      return;
    }
    if (!req) {
      this.addParticipant();
      return;
    }
    const camp = this.camp()!;
    this.form.patchValue({
      primaryMobile: req.primaryMobile,
      confirmMobile: req.confirmMobile,
      email: req.email ?? '',
      additionalMobile: req.additionalMobile ?? '',
    });
    for (const p of req.participants) {
      const g = this.newParticipant();
      const allNights = camp.accommodationNights.length > 1 && p.accommodationNights.length === camp.accommodationNights.length;
      g.patchValue({
        fullName: p.fullName,
        age: p.age,
        gender: p.gender,
        churchName: p.churchName,
        place: p.place,
        attendance: Object.fromEntries(camp.eventDates.map((d) => [d, p.attendanceDates.includes(d)])),
        needsAccommodation: p.accommodationType ? 'yes' : 'no',
        accommodationType: p.accommodationType,
        matDormitory: p.matDormitory,
        nightChoice: !p.accommodationType ? null : allNights ? 'ALL' : p.accommodationNights[0] ?? null,
        accommodationPreference: p.accommodationPreference ?? '',
      });
      this.participants.push(g);
    }
  }
}
