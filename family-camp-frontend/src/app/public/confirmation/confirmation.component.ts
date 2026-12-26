import { Component, computed, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { BookingDraftService } from '../core/booking-draft.service';
import { PublicApiService } from '../core/public-api.service';
import { errorKey } from '../core/public-errors';
import { HelpContactsComponent } from '../shell/help-contacts.component';
import { CampDatePipe, InrPipe } from '../core/public-format';

/** docs/03 §4 step 7: result and printable receipt; the state comes from backend verification only. */
@Component({
  selector: 'app-confirmation',
  standalone: true,
  imports: [RouterLink, MatCardModule, MatButtonModule, MatIconModule, TranslateModule, InrPipe,
    CampDatePipe, HelpContactsComponent, BusyLabelComponent, SlowNoticeComponent],
  template: `
    <div class="page">
    @if (result(); as r) {
      <section class="pub-result" [attr.data-result]="r">
        <mat-icon class="pub-result__icon" aria-hidden="true">{{ icon() }}</mat-icon>
        <h1 class="page-title">{{ 'result.title.' + r | translate }}</h1>
        <p>{{ 'result.text.' + r | translate }}</p>
        @if (r === 'PAYMENT_PENDING') {
          @if (draft.verifyInterrupted()) {
            <p class="notice notice--timer" role="status">{{ 'result.connectionLost' | translate }}</p>
          }
          @if (draft.lastVerify()) {
            <div class="pub-recheck pub-no-print">
              <button mat-flat-button class="cta" type="button" (click)="checkAgain()" [disabled]="checking()">
                <app-busy [busy]="checking()" [busyText]="'state.checking' | translate"><mat-icon>refresh</mat-icon> {{ 'result.checkAgain' | translate }}</app-busy>
              </button>
              <app-slow-notice [active]="checking()" [after]="10000">{{ 'state.slowVerify' | translate }}</app-slow-notice>
              @if (checkMessage()) {
                <p class="form-error" role="alert">{{ checkMessage()! | translate }}</p>
              }
            </div>
          }
        }
      </section>
    } @else {
      <h1 class="page-title">{{ 'result.title.UNKNOWN' | translate }}</h1>
      <p>{{ 'result.text.UNKNOWN' | translate }}</p>
    }

    <mat-card class="section-card pub-receipt">
      <mat-card-content>
        <p class="ref-block">{{ 'common.bookingReference' | translate }}<strong class="pub-ref">{{ reference() }}</strong></p>
        @if (verification(); as v) {
          <p>{{ 'result.paymentStatus' | translate }}: <strong>{{ 'status.payment.' + v.paymentStatus | translate }}</strong></p>
        }
        @if (quote(); as q) {
          <p>{{ (paid() ? 'result.amountPaid' : 'payment.amount') | translate }}: <strong>{{ q.payableTotal | inr }}</strong></p>
          @if (q.subsidyWaived > 0 || q.giftAmount > 0) {
            <dl class="pub-price">
              <div><dt>{{ 'price.registrationTotal' | translate }}</dt><dd>{{ q.registrationTotal | inr }}</dd></div>
              @if (q.accommodationGross > 0) {
                <div><dt>{{ 'price.accommodationNet' | translate }}</dt><dd>{{ q.accommodationNet | inr }}</dd></div>
              }
              @if (q.subsidyWaived > 0) {
                <div><dt>{{ 'price.subsidyWaived' | translate }}</dt><dd>{{ q.subsidyWaived | inr }}</dd></div>
              }
              <div><dt>{{ 'price.gift' | translate }}</dt><dd>{{ q.giftAmount | inr }}</dd></div>
            </dl>
          }
          @if (paid()) {
            @if (q.subsidyOptOut && q.subsidyWaived > 0) {
              <p class="notice notice--thanks" data-thanks="subsidy">{{ 'support.optOutThanks' | translate }}</p>
            }
            @if (q.giftAmount > 0) {
              <p class="notice notice--thanks" data-thanks="gift">{{ 'support.giftThanks' | translate: { amount: (q.giftAmount | inr) } }}</p>
            }
          }
        }
        @if (request(); as req) {
          <p>{{ 'result.participantCount' | translate: { n: req.participants.length } }}</p>
          <ul class="pub-receipt__list">
            @for (p of req.participants; track $index) {
              <li>
                <strong>{{ p.fullName }}</strong>
                <span>@for (d of p.attendanceDates; track d; let last = $last) { {{ d | campDate: 'dayMonth' }}@if (!last) {, } }</span>
                @if (p.accommodationType) {
                  <span>{{ 'accommodation.type.' + p.accommodationType | translate }}:
                  @for (n of p.accommodationNights; track n; let last = $last) { {{ 'review.nightShort' | translate: { night: (n | campDate: 'dayMonth') } }}@if (!last) {, } }</span>
                  <span class="muted">{{ 'result.roomPending' | translate }}</span>
                }
              </li>
            }
          </ul>
          @if (paid()) {
            @if (req.email) {
              <p>{{ 'result.emailSent' | translate: { email: req.email } }}</p>
            } @else {
              <p class="notice">{{ 'result.saveReference' | translate }}</p>
            }
          }
        }
      </mat-card-content>
      <mat-card-actions class="action-row pub-no-print">
        @if (paid()) {
          <button mat-stroked-button type="button" (click)="print()"><mat-icon>print</mat-icon> {{ 'result.print' | translate }}</button>
        }
        @if (result() === 'PAYMENT_FAILED') {
          <a mat-flat-button class="cta" [routerLink]="['/booking/payment', reference()]">{{ 'result.tryAgain' | translate }}</a>
        }
        <a mat-button routerLink="/booking/lookup">{{ 'nav.lookup' | translate }}</a>
        <button mat-button type="button" (click)="newBooking()">{{ 'result.newBooking' | translate }}</button>
      </mat-card-actions>
    </mat-card>
    <app-help-contacts class="pub-no-print" />
    </div>
  `,
})
export class ConfirmationComponent {
  readonly reference = input.required<string>();

  readonly draft = inject(BookingDraftService);
  private readonly router = inject(Router);
  private readonly api = inject(PublicApiService);

  readonly checking = signal(false);
  readonly checkMessage = signal<string | null>(null);

  readonly verification = computed(() => {
    const v = this.draft.verification();
    return v && v.bookingReference === this.reference() ? v : null;
  });
  readonly result = computed(() => this.verification()?.result ?? null);
  readonly paid = computed(() => this.result() === 'CONFIRMED' || this.result() === 'PAYMENT_REVIEW');
  readonly request = computed(() => (this.verification() ? this.draft.request() : null));
  readonly quote = computed(() => (this.verification() ? this.draft.quote() : null));
  readonly icon = computed(() =>
    ({ CONFIRMED: 'check_circle', PAYMENT_REVIEW: 'hourglass_top', PAYMENT_PENDING: 'hourglass_top', PAYMENT_FAILED: 'error' })[
      this.result() ?? 'PAYMENT_PENDING'
    ],
  );

  /** Asks the backend again for the same payment (idempotent; never starts a new payment). */
  checkAgain(): void {
    const req = this.draft.lastVerify();
    if (!req || this.checking()) {
      return;
    }
    this.checking.set(true);
    this.checkMessage.set(null);
    this.api.verify(req).subscribe({
      next: (v) => {
        this.checking.set(false);
        this.draft.verifyInterrupted.set(false);
        this.draft.setVerification(v);
        if (v.result === 'PAYMENT_PENDING') {
          this.checkMessage.set('result.stillPending');
        }
      },
      error: (e: unknown) => {
        this.checking.set(false);
        const unreachable = isConnectionError(e) || (e instanceof ApiError && e.code === 'PAYMENT_PROVIDER_UNAVAILABLE');
        this.draft.verifyInterrupted.set(unreachable);
        this.checkMessage.set(unreachable ? 'result.stillUnreachable' : errorKey(e));
      },
    });
  }

  print(): void {
    window.print();
  }

  newBooking(): void {
    this.draft.clear();
    this.router.navigate(['/register']);
  }
}
