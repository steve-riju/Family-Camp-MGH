import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { BookingDraftService } from '../core/booking-draft.service';
import { CampStore } from '../core/camp.store';
import { PublicApiService } from '../core/public-api.service';
import { errorKey, unavailableSelections } from '../core/public-errors';
import { CampDatePipe, InrPipe } from '../core/public-format';
import { Quote } from '../core/public.models';

/** docs/03 §4 step 5: backend-calculated review, consent, then booking + hold + Razorpay order. */
@Component({
  selector: 'app-review',
  standalone: true,
  imports: [FormsModule, RouterLink, MatCardModule, MatButtonModule, MatCheckboxModule, MatIconModule,
    TranslateModule, InrPipe, CampDatePipe, BusyLabelComponent, SkeletonComponent, SlowNoticeComponent],
  template: `
    <div class="page">
    <h1 class="page-title">{{ 'review.title' | translate }}</h1>
    @if (busy() && !quote()) {
      <app-skeleton kind="cards" [rows]="2" [label]="'state.calculating' | translate" />
      <app-slow-notice [active]="busy()">{{ 'state.slowGeneral' | translate }}</app-slow-notice>
    }
    @if (error() && !quote()) {
      <div class="notice notice--final" role="alert">
        <p>{{ error()! | translate }}</p>
        @for (u of unavailable(); track u.nightDate + u.type + u.pool) {
          <p>• {{ u.nightDate | campDate }} – {{ 'accommodation.pool.' + u.type + '_' + u.pool | translate }}</p>
        }
        @for (m of fieldMessages(); track m) {
          <p>• {{ m }}</p>
        }
        <div class="action-row">
          @if (loadRetryable()) {
            <button mat-flat-button color="primary" type="button" [disabled]="busy()" (click)="loadQuote()">
              <app-busy [busy]="busy()" [busyText]="'state.retrying' | translate"><mat-icon>refresh</mat-icon> {{ 'errors.retry' | translate }}</app-busy>
            </button>
          }
          <a mat-stroked-button routerLink="/register">{{ 'review.edit' | translate }}</a>
        </div>
      </div>
    }

    @if (quote(); as q) {
      @if (request(); as r) {
        <mat-card class="section-card">
          <mat-card-header><mat-card-title>{{ 'register.contactStep' | translate }}</mat-card-title></mat-card-header>
          <mat-card-content>
            <dl class="pub-contact">
              <div><dt>{{ 'register.primaryMobile' | translate }}</dt><dd>{{ r.primaryMobile }}</dd></div>
              <div><dt>{{ 'review.email' | translate }}</dt><dd>{{ r.email || ('review.notGiven' | translate) }}</dd></div>
              @if (r.additionalMobile) {
                <div><dt>{{ 'register.additionalMobile' | translate }}</dt><dd>{{ r.additionalMobile }}</dd></div>
              }
            </dl>
            <p class="muted">{{ 'review.contactNote' | translate }}</p>
            <a mat-stroked-button routerLink="/register">{{ 'review.edit' | translate }}</a>
          </mat-card-content>
        </mat-card>
      }
      @for (pq of q.participants; track pq.participantIndex) {
        @if (request()!.participants[pq.participantIndex]; as p) {
          <mat-card class="section-card">
            <mat-card-header>
              <mat-card-title>{{ p.fullName }}</mat-card-title>
              <mat-card-subtitle>{{ 'review.ageCategory' | translate: { age: p.age } }} <span class="chip">{{ 'category.' + pq.ageCategory | translate }}</span></mat-card-subtitle>
            </mat-card-header>
            <mat-card-content>
              <p><strong>{{ 'participant.attendance' | translate }}:</strong>
                @for (d of p.attendanceDates; track d; let last = $last) { {{ d | campDate }}@if (!last) {, } }
              </p>
              <p><strong>{{ 'participant.needAccommodation' | translate }}:</strong>
                @if (p.accommodationType) {
                  {{ 'accommodation.type.' + p.accommodationType | translate }}
                  @if (p.matDormitory) { ({{ 'accommodation.dorm.' + p.matDormitory | translate }}) }
                  – @for (n of p.accommodationNights; track n; let last = $last) { {{ 'review.nightShort' | translate: { night: (n | campDate: 'dayMonth') } }}@if (!last) {, } }
                } @else {
                  {{ 'common.no' | translate }}
                }
              </p>
              <dl class="pub-price">
                <div><dt>{{ 'price.registration' | translate }}</dt><dd>{{ pq.registrationFee | inr }}</dd></div>
                @if (pq.accommodationType) {
                  <div><dt>{{ 'price.accommodationGross' | translate }}</dt><dd>{{ pq.accommodationGross | inr }}</dd></div>
                  @if (pq.accommodationSubsidy > 0) {
                    <div><dt>{{ 'price.subsidy' | translate }}</dt><dd>−{{ pq.accommodationSubsidy | inr }}</dd></div>
                  }
                  <div><dt>{{ 'price.accommodationNet' | translate }}</dt><dd>{{ pq.accommodationNet | inr }}</dd></div>
                }
                <div class="pub-price__total"><dt>{{ 'price.participantTotal' | translate }}</dt><dd>{{ pq.participantPayable | inr }}</dd></div>
              </dl>
            </mat-card-content>
          </mat-card>
        }
      }

      <mat-card class="section-card section-card--summary">
        <mat-card-header><mat-card-title>{{ 'review.summary' | translate }}</mat-card-title></mat-card-header>
        <mat-card-content>
          <p>{{ 'review.counts' | translate: { total: summary().total, adults: summary().adults, children: summary().children } }}</p>
          <p><strong>{{ 'review.headcount' | translate }}:</strong>
            @for (h of summary().attendance; track h.date; let last = $last) { {{ h.date | campDate: 'dayMonth' }}: {{ h.count }}@if (!last) {; } }
          </p>
          @if (q.availability.length) {
            <p><strong>{{ 'review.accommodationNeeds' | translate }}:</strong></p>
            <ul class="pub-avail">
              @for (a of q.availability; track a.nightDate + a.type + a.pool) {
                <li>
                  <span>{{ 'review.nightShort' | translate: { night: (a.nightDate | campDate: 'dayMonth') } }} – {{ 'accommodation.pool.' + a.type + '_' + a.pool | translate }} × {{ a.requested }}</span>
                  <span class="pill" [attr.data-state]="a.available ? 'OPEN' : 'CLOSED'">
                    {{ (a.available ? 'availability.available' : 'availability.soldOut') | translate }}
                  </span>
                </li>
              }
            </ul>
          }
          <dl class="pub-price">
            <div><dt>{{ 'price.grossTotal' | translate }}</dt><dd>{{ q.grossTotal | inr }}</dd></div>
            @if (q.subsidyTotal > 0) {
              <div><dt>{{ 'price.subsidyTotal' | translate }}</dt><dd>−{{ q.subsidyTotal | inr }}</dd></div>
            }
            <div class="pub-price__total"><dt>{{ 'price.payable' | translate }}</dt><dd>{{ q.payableTotal | inr }}</dd></div>
          </dl>
        </mat-card-content>
      </mat-card>

      @if (!q.allAvailable) {
        <p class="notice notice--final" role="alert">{{ 'review.unavailableNotice' | translate }}</p>
      }

      <mat-card class="section-card">
        <mat-card-content>
          <p class="muted">{{ 'privacy.lookupNotice' | translate }}</p>
          <p class="muted legal-links">{{ 'legal.readBefore' | translate }}
            <a routerLink="/privacy" target="_blank">{{ 'legal.privacyTitle' | translate }}</a>
            <a routerLink="/refund-policy" target="_blank">{{ 'legal.refundTitle' | translate }}</a>
          </p>
          <mat-checkbox [(ngModel)]="accepted">{{ 'review.accept' | translate: { version: camp()?.termsVersion ?? '' } }}</mat-checkbox>
          @if (hasAccommodation()) {
            <p class="notice">{{ 'review.holdNotice' | translate: { minutes: camp()?.holdMinutes ?? 5 } }}</p>
          }
          <p class="muted">{{ 'review.fullPayment' | translate }}</p>
          @if (termsMissing()) {
            <p class="notice notice--final" role="alert">{{ 'review.termsMissing' | translate }}</p>
          }
          @if (error()) {
            <div class="notice notice--final" role="alert">
              <p>{{ error()! | translate }}</p>
              @for (u of unavailable(); track u.nightDate + u.type + u.pool) {
                <p>• {{ u.nightDate | campDate }} – {{ 'accommodation.pool.' + u.type + '_' + u.pool | translate }}</p>
              }
              @for (m of fieldMessages(); track m) {
                <p>• {{ m }}</p>
              }
            </div>
          }
        </mat-card-content>
        <mat-card-actions class="action-row">
          <a mat-button routerLink="/register">{{ 'review.edit' | translate }}</a>
          <button mat-flat-button class="cta" type="button" [disabled]="!accepted || busy() || !q.allAvailable || termsMissing()" (click)="pay()">
            <app-busy [busy]="busy()" [busyText]="'state.reserving' | translate">{{ 'review.continueToPayment' | translate: { amount: (q.payableTotal | inr) } }}</app-busy>
          </button>
        </mat-card-actions>
        <app-slow-notice [active]="busy()">{{ 'state.slowBooking' | translate }}</app-slow-notice>
      </mat-card>
    }
    </div>
  `,
})
export class ReviewComponent implements OnInit {
  private readonly api = inject(PublicApiService);
  private readonly draft = inject(BookingDraftService);
  private readonly router = inject(Router);
  readonly camp = inject(CampStore).camp;

  readonly request = this.draft.request;
  readonly quote = signal<Quote | null>(null);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly unavailable = signal<{ nightDate: string; type: string; pool: string }[]>([]);
  readonly fieldMessages = signal<string[]>([]);
  /** The total could not be calculated because the server was unreachable (safe to ask again: read-only). */
  readonly loadRetryable = signal(false);
  accepted = false;

  /** Bookings record the accepted terms version; the backend refuses them until one is published. */
  readonly termsMissing = computed(() => !!this.camp() && !this.camp()!.termsVersion);

  readonly hasAccommodation = computed(() => (this.request()?.participants ?? []).some((p) => p.accommodationType));

  readonly summary = computed(() => {
    const q = this.quote();
    const req = this.request();
    const adults = q?.participants.filter((p) => p.ageCategory === 'ADULT').length ?? 0;
    const dates = new Map<string, number>();
    for (const p of req?.participants ?? []) {
      for (const d of p.attendanceDates) {
        dates.set(d, (dates.get(d) ?? 0) + 1);
      }
    }
    return {
      total: q?.participants.length ?? 0,
      adults,
      children: (q?.participants.length ?? 0) - adults,
      attendance: [...dates.entries()].sort().map(([date, count]) => ({ date, count })),
    };
  });

  ngOnInit(): void {
    const req = this.request();
    if (!req) {
      this.router.navigate(['/register']);
      return;
    }
    this.loadQuote();
  }

  loadQuote(): void {
    const req = this.request();
    if (!req) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.loadRetryable.set(false);
    this.api.quote(req).subscribe({
      next: (q) => {
        this.quote.set(q);
        this.draft.setQuote(q);
        this.busy.set(false);
      },
      error: (e) => {
        this.fail(e);
        this.loadRetryable.set(isConnectionError(e) || (e instanceof ApiError && e.code === 'RATE_LIMITED'));
      },
    });
  }

  pay(): void {
    const req = this.request();
    if (!req || !this.accepted) {
      return;
    }
    if (this.busy()) {
      return; // double tap: the first request is still running
    }
    const body = { ...req, termsAccepted: true };
    this.busy.set(true);
    this.error.set(null);
    this.api.createBooking(body, this.draft.idempotencyKeyFor(body)).subscribe({
      next: (checkout) => {
        this.draft.setCheckout(checkout);
        this.router.navigate(['/booking/payment', checkout.bookingReference]);
      },
      error: (e) => this.fail(e),
    });
  }

  private fail(e: unknown): void {
    this.busy.set(false);
    this.error.set(errorKey(e));
    this.unavailable.set(unavailableSelections(e));
    // Field-level server messages are English; they are shown only as a fallback detail list.
    this.fieldMessages.set(
      e instanceof ApiError && e.code === 'VALIDATION_ERROR' ? Object.values(e.fieldErrors) : [],
    );
  }
}
