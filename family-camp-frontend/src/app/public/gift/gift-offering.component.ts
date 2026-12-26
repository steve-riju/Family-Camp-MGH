import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { Router } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { CampStore } from '../core/camp.store';
import { GiftOfferingService, parseOfferingRupees, receiptRoute } from '../core/gift-offering.service';
import { indianMobileValidator, normalizeIndianMobile } from '../core/indian-mobile';
import { PublicApiService } from '../core/public-api.service';
import { errorKey } from '../core/public-errors';
import { InrPipe } from '../core/public-format';
import { GiftOffering, GiftOfferingRequest } from '../core/public.models';

/** Quick amounts in paise (suggestions only; any amount from ₹1 is accepted). */
const QUICK_AMOUNTS = [50000, 100000, 250000, 500000];

/**
 * V14 standalone gift offering: anyone can give towards camp expenses without registering. Only the amount is
 * required. Payment is confirmed by the backend after Razorpay verification; then the receipt page is shown.
 */
@Component({
  selector: 'app-gift-offering',
  standalone: true,
  imports: [ReactiveFormsModule, MatCardModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatIconModule,
    TranslateModule, InrPipe, BusyLabelComponent],
  template: `
    <div class="page gift">
      <h1 class="page-title">{{ 'giftOffering.title' | translate }}</h1>
      <p class="gift__lede">{{ 'giftOffering.lede' | translate }}</p>

      <mat-card class="section-card">
        <form [formGroup]="form" (ngSubmit)="give()" novalidate>
          <mat-card-content>
            <fieldset class="gift__fieldset">
              <legend class="gift__legend">{{ 'giftOffering.amountLegend' | translate }}</legend>
              <div class="gift__quick" role="group" [attr.aria-label]="'giftOffering.quickLabel' | translate">
                @for (q of quick; track q) {
                  <button type="button" class="gift__chip" [class.is-on]="amountPaise() === q" [attr.aria-pressed]="amountPaise() === q"
                          [disabled]="busy()" (click)="pick(q)">{{ q | inr }}</button>
                }
              </div>
              <mat-form-field appearance="outline" class="full-width gift__amount">
                <mat-label>{{ 'giftOffering.amountLabel' | translate }}</mat-label>
                <span matTextPrefix>₹&nbsp;</span>
                <input matInput formControlName="amount" inputmode="decimal" autocomplete="off" maxlength="18" data-testid="amount" />
                <mat-hint>{{ 'giftOffering.amountHint' | translate }}</mat-hint>
                @if (amountError(); as k) { <mat-error>{{ k | translate }}</mat-error> }
              </mat-form-field>
            </fieldset>

            <fieldset class="gift__fieldset">
              <legend class="gift__legend">{{ 'giftOffering.detailsLegend' | translate }}</legend>
              <p class="fine gift__fine">{{ 'giftOffering.detailsHint' | translate }}</p>
              <div class="form-grid">
                <mat-form-field appearance="outline" class="span-2">
                  <mat-label>{{ 'giftOffering.name' | translate }}</mat-label>
                  <input matInput formControlName="name" maxlength="100" autocomplete="name" />
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'giftOffering.mobile' | translate }}</mat-label>
                  <input matInput formControlName="mobile" inputmode="tel" maxlength="20" autocomplete="tel" />
                  <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'giftOffering.email' | translate }}</mat-label>
                  <input matInput formControlName="email" type="email" maxlength="254" autocomplete="email" />
                  <mat-hint>{{ 'giftOffering.emailHint' | translate }}</mat-hint>
                  <mat-error>{{ 'validation.email' | translate }}</mat-error>
                </mat-form-field>
              </div>
            </fieldset>

            <section class="gift__summary" aria-live="polite" data-testid="summary">
              <span class="gift__summary-label">{{ 'giftOffering.summaryLabel' | translate }}</span>
              <span class="gift__summary-amount">{{ amountPaise() ? (amountPaise()! | inr) : '—' }}</span>
              <span class="fine">{{ 'giftOffering.voluntary' | translate }}</span>
            </section>

            @if (message()) { <p class="form-error" role="alert">{{ message()! | translate }}</p> }
          </mat-card-content>
          <mat-card-actions class="action-row">
            <button mat-flat-button class="cta" type="submit" [disabled]="busy()" data-testid="give">
              <app-busy [busy]="busy()" [busyText]="'state.openingPayment' | translate">
                @if (amountPaise()) { {{ 'giftOffering.give' | translate: { amount: (amountPaise()! | inr) } }} }
                @else { {{ 'giftOffering.giveNoAmount' | translate }} }
              </app-busy>
            </button>
          </mat-card-actions>
        </form>
      </mat-card>
      <p class="fine gift__secure"><mat-icon aria-hidden="true">lock</mat-icon>{{ 'giftOffering.secure' | translate }}</p>
    </div>
  `,
})
export class GiftOfferingComponent {
  private readonly api = inject(PublicApiService);
  private readonly gifts = inject(GiftOfferingService);
  private readonly router = inject(Router);
  private readonly camp = inject(CampStore).camp;

  readonly quick = QUICK_AMOUNTS;
  readonly busy = signal(false);
  readonly message = signal<string | null>(null);
  readonly form = new FormGroup({
    amount: new FormControl('', { nonNullable: true }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(100)] }),
    mobile: new FormControl('', { nonNullable: true, validators: [indianMobileValidator] }),
    email: new FormControl('', { nonNullable: true, validators: [Validators.email, Validators.maxLength(254)] }),
  });
  private readonly amountText = toSignal(this.form.controls.amount.valueChanges, { initialValue: '' });
  private readonly submitted = signal(false);
  /** Server-side amount error (e.g. above the configured ceiling), shown until the amount changes. */
  private readonly serverAmountError = signal<string | null>(null);

  readonly parsed = computed(() => parseOfferingRupees(this.amountText()));
  readonly amountPaise = computed(() => {
    const p = this.parsed();
    return 'paise' in p ? p.paise : null;
  });
  readonly amountError = computed(() => {
    const p = this.parsed();
    if ('paise' in p) {
      return this.serverAmountError();
    }
    return p.error === 'required' && !this.submitted() ? null : 'giftOffering.amountError.' + p.error;
  });

  constructor() {
    this.form.controls.amount.valueChanges.subscribe(() => {
      this.serverAmountError.set(null);
      this.syncAmountValidity();
    });
  }

  pick(paise: number): void {
    this.form.controls.amount.setValue(String(paise / 100));
    this.form.controls.amount.markAsTouched();
  }

  give(): void {
    if (this.busy()) {
      return;
    }
    this.submitted.set(true);
    this.message.set(null);
    this.form.markAllAsTouched();
    this.syncAmountValidity();
    const paise = this.amountPaise();
    if (paise === null || this.form.invalid) {
      return;
    }
    const v = this.form.getRawValue();
    const req: GiftOfferingRequest = {
      amountPaise: paise,
      contributorName: v.name.trim() || null,
      contributorMobile: normalizeIndianMobile(v.mobile) ?? null,
      contributorEmail: v.email.trim() || null,
    };
    this.busy.set(true);
    this.api.createGiftOffering(req, this.gifts.idempotencyKeyFor(req)).subscribe({
      next: (o) => void this.pay(o, req),
      error: (e: unknown) => {
        this.busy.set(false);
        this.showServerErrors(e);
      },
    });
  }

  private async pay(o: GiftOffering, req: GiftOfferingRequest): Promise<void> {
    if (o.status === 'SUCCESSFUL' || !o.razorpay) {
      this.openReceipt(o); // this exact request was already paid (or cannot be paid here)
      return;
    }
    const result = await this.gifts.pay(o, this.camp()?.eventName ?? 'Family Camp 2027', o.receiptNumber,
      { mobile: req.contributorMobile ?? null, email: req.contributorEmail ?? null });
    switch (result.kind) {
      case 'answered':
        this.openReceipt(result.offering);
        return;
      case 'unconfirmed':
        this.openReceipt(o); // the receipt page checks the status safely; never "failed" for a lost connection
        return;
      case 'dismissed':
        this.busy.set(false);
        this.message.set('giftOffering.notCompleted');
        return;
      case 'rejected':
        this.busy.set(false);
        this.message.set(errorKey(result.error));
        return;
      case 'checkoutUnavailable':
        this.busy.set(false);
        this.message.set('payment.checkoutUnavailable');
        return;
    }
  }

  private openReceipt(o: GiftOffering): void {
    if (o.status === 'SUCCESSFUL') {
      this.gifts.forgetKey();
    }
    const r = receiptRoute(o);
    void this.router.navigate(r.commands, { fragment: r.fragment, state: { offering: o } });
  }

  private syncAmountValidity(): void {
    const c = this.form.controls.amount;
    const invalid = this.amountError() !== null || (this.submitted() && this.amountPaise() === null);
    c.setErrors(invalid ? { amount: true } : null);
  }

  private showServerErrors(e: unknown): void {
    if (e instanceof ApiError && e.code === 'VALIDATION_ERROR') {
      const f = e.fieldErrors ?? {};
      if (f['amountPaise']) {
        this.serverAmountError.set('giftOffering.amountError.server');
        this.syncAmountValidity();
      }
      if (f['contributorMobile']) {
        this.form.controls.mobile.setErrors({ server: true });
      }
      if (f['contributorEmail']) {
        this.form.controls.email.setErrors({ server: true });
      }
      this.message.set('errors.VALIDATION_ERROR');
      return;
    }
    this.message.set(errorKey(e));
  }
}
