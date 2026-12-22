import { Component, computed, inject, input } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { BookingDraftService } from '../core/booking-draft.service';
import { HelpContactsComponent } from '../shell/help-contacts.component';
import { CampDatePipe, InrPipe } from '../core/public-format';

/** docs/03 §4 step 7: result and printable receipt; the state comes from backend verification only. */
@Component({
  selector: 'app-confirmation',
  standalone: true,
  imports: [RouterLink, MatCardModule, MatButtonModule, MatIconModule, TranslateModule, InrPipe, CampDatePipe,
    HelpContactsComponent],
  template: `
    <div class="page">
    @if (result(); as r) {
      <section class="pub-result" [attr.data-result]="r">
        <mat-icon class="pub-result__icon" aria-hidden="true">{{ icon() }}</mat-icon>
        <h1 class="page-title">{{ 'result.title.' + r | translate }}</h1>
        <p>{{ 'result.text.' + r | translate }}</p>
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

  private readonly draft = inject(BookingDraftService);
  private readonly router = inject(Router);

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

  print(): void {
    window.print();
  }

  newBooking(): void {
    this.draft.clear();
    this.router.navigate(['/register']);
  }
}
