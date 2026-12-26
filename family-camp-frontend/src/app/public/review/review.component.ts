import { Component, OnDestroy, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { BookingDraftService } from '../core/booking-draft.service';
import { CampStore } from '../core/camp.store';
import { PublicApiService } from '../core/public-api.service';
import { errorKey, unavailableSelections } from '../core/public-errors';
import { CampDatePipe, InrPipe, parseGiftRupees } from '../core/public-format';
import { BookingRequest, Quote } from '../core/public.models';

/** Wait this long after the last keystroke in the gift field before asking the backend for a new total. */
const GIFT_DEBOUNCE_MS = 400;

/** docs/03 §4 step 5: backend-calculated review, consent, then booking + hold + Razorpay order. */
@Component({
  selector: 'app-review',
  standalone: true,
  imports: [FormsModule, RouterLink, MatCardModule, MatButtonModule, MatCheckboxModule, MatIconModule, MatFormFieldModule,
    MatInputModule, MatRadioModule,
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
                  @if (pq.accommodationSubsidyWaived > 0) {
                    <div><dt>{{ 'price.subsidyWaived' | translate }}</dt><dd>{{ pq.accommodationSubsidyWaived | inr }}</dd></div>
                  }
                  <div><dt>{{ 'price.accommodationNet' | translate }}</dt><dd>{{ pq.accommodationNet | inr }}</dd></div>
                }
                <div class="pub-price__total"><dt>{{ 'price.participantTotal' | translate }}</dt><dd>{{ pq.participantPayable | inr }}</dd></div>
              </dl>
            </mat-card-content>
          </mat-card>
        }
      }

      <mat-card class="section-card support">
        <mat-card-header><mat-card-title>{{ 'support.title' | translate }}</mat-card-title></mat-card-header>
        <mat-card-content>
          @if (q.accommodationGross > 0 && (q.subsidyAvailable > 0 || q.subsidyOptOut)) {
            <p class="support__question" id="subsidy-q">{{ 'support.subsidyQuestion' | translate }}</p>
            <mat-radio-group class="support__choices" color="primary" aria-labelledby="subsidy-q" [ngModel]="optOut()" (ngModelChange)="setOptOut($event)">
              <mat-radio-button [value]="false">
                <span class="support__text"><span class="support__label">{{ 'support.optSubsidised' | translate }}</span><span class="support__hint">{{ 'support.optSubsidisedHint' | translate: { amount: (q.accommodationGross - q.subsidyAvailable | inr), subsidy: (q.subsidyAvailable | inr) } }}</span></span>
              </mat-radio-button>
              <mat-radio-button [value]="true">
                <span class="support__text"><span class="support__label">{{ 'support.optFull' | translate }}</span><span class="support__hint">{{ 'support.optFullHint' | translate: { amount: (q.accommodationGross | inr), difference: (q.subsidyAvailable | inr) } }}</span></span>
              </mat-radio-button>
            </mat-radio-group>
            @if (q.subsidyOptOut) {
              <dl class="pub-price">
                <div><dt>{{ 'price.originalAccommodation' | translate }}</dt><dd>{{ q.accommodationGross | inr }}</dd></div>
                <div><dt>{{ 'price.subsidyWaived' | translate }}</dt><dd>{{ q.subsidyWaived | inr }}</dd></div>
                <div class="pub-price__total"><dt>{{ 'price.finalAccommodation' | translate }}</dt><dd>{{ q.accommodationNet | inr }}</dd></div>
              </dl>
              <p class="notice notice--thanks" role="status">{{ 'support.optOutThanks' | translate }}</p>
            }
          }
          <p class="support__question">{{ 'support.giftQuestion' | translate }}</p>
          <mat-form-field class="support__gift">
            <mat-label>{{ 'support.giftLabel' | translate }}</mat-label>
            <span matTextPrefix>₹&nbsp;</span>
            <input matInput inputmode="decimal" autocomplete="off" maxlength="16" [ngModel]="giftText()"
                   (ngModelChange)="onGiftInput($event)" (blur)="flushGift()" [attr.aria-invalid]="!!giftError()"
                   aria-describedby="gift-hint" />
            <mat-hint id="gift-hint">{{ 'support.giftHint' | translate }}</mat-hint>
          </mat-form-field>
          @if (giftError(); as ge) {
            <p class="notice notice--final" role="alert">{{ ge | translate }}</p>
          }
          @if (q.giftAmount > 0 && !giftError()) {
            <p class="notice notice--thanks" role="status">{{ 'support.giftThanks' | translate: { amount: (q.giftAmount | inr) } }}</p>
          }
        </mat-card-content>
      </mat-card>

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
          <dl class="pub-price" aria-live="polite" [attr.aria-busy]="requoting()">
            <div><dt>{{ 'price.registrationTotal' | translate }}</dt><dd>{{ q.registrationTotal | inr }}</dd></div>
            @if (q.accommodationGross > 0) {
              <div><dt>{{ 'price.accommodationGross' | translate }}</dt><dd>{{ q.accommodationGross | inr }}</dd></div>
              @if (q.accommodationSubsidy > 0) {
                <div><dt>{{ 'price.subsidyTotal' | translate }}</dt><dd>−{{ q.accommodationSubsidy | inr }}</dd></div>
              }
              @if (q.subsidyWaived > 0) {
                <div><dt>{{ 'price.subsidyWaived' | translate }}</dt><dd>{{ q.subsidyWaived | inr }}</dd></div>
              }
              <div><dt>{{ 'price.accommodationNet' | translate }}</dt><dd>{{ q.accommodationNet | inr }}</dd></div>
            }
            <div><dt>{{ 'price.gift' | translate }}</dt><dd>{{ q.giftAmount | inr }}</dd></div>
            <div class="pub-price__total"><dt>{{ 'price.payable' | translate }}</dt><dd>{{ q.payableTotal | inr }}</dd></div>
          </dl>
          @if (requoting()) {
            <p class="muted" role="status">{{ 'support.updating' | translate }}</p>
          } @else if (stale()) {
            <div class="notice notice--final" role="alert">
              <p>{{ 'support.totalNotUpdated' | translate }}</p>
              <button mat-stroked-button type="button" (click)="requote()"><mat-icon>refresh</mat-icon> {{ 'errors.retry' | translate }}</button>
            </div>
          }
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
          <button mat-flat-button class="cta" type="button" [disabled]="!accepted || busy() || !q.allAvailable || termsMissing() || !quoteCurrent()" (click)="pay()">
            <app-busy [busy]="busy()" [busyText]="'state.reserving' | translate">{{ 'review.continueToPayment' | translate: { amount: (q.payableTotal | inr) } }}</app-busy>
          </button>
        </mat-card-actions>
        <app-slow-notice [active]="busy()">{{ 'state.slowBooking' | translate }}</app-slow-notice>
      </mat-card>
    }
    </div>
  `,
})
export class ReviewComponent implements OnInit, OnDestroy {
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

  /** V13 choices, kept in the draft request so they survive edits and drive the idempotency key. */
  readonly optOut = computed(() => !!this.request()?.subsidyOptOut);
  readonly giftText = signal('');
  readonly giftError = signal<string | null>(null);
  /** A new total is being calculated after a choice changed (the old one stays visible). */
  readonly requoting = signal(false);
  /** The shown total does not match the current choices (gift being typed, or the last update failed). */
  readonly stale = signal(false);
  private giftPending = false;
  private giftTimer: ReturnType<typeof setTimeout> | null = null;
  private quoteSub: Subscription | null = null;

  /** Payment is offered only for a total the backend calculated for exactly these choices. */
  readonly quoteCurrent = computed(() => !this.requoting() && !this.stale() && !this.giftError());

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
    const gift = req.giftPaise ?? 0;
    this.giftText.set(gift > 0 ? (gift % 100 === 0 ? String(gift / 100) : (gift / 100).toFixed(2)) : '');
    this.loadQuote();
  }

  ngOnDestroy(): void {
    this.clearGiftTimer();
    this.quoteSub?.unsubscribe();
  }

  setOptOut(value: boolean): void {
    this.updateChoices({ subsidyOptOut: value });
  }

  onGiftInput(text: string): void {
    this.giftText.set(text);
    const parsed = parseGiftRupees(text);
    this.clearGiftTimer();
    if ('error' in parsed) {
      this.giftError.set(parsed.error === 'tooLarge' ? 'support.giftTooLarge' : 'support.giftInvalid');
      this.giftPending = false;
      return;
    }
    this.giftError.set(null);
    if (parsed.paise === (this.request()?.giftPaise ?? 0)) {
      this.giftPending = false;
      this.stale.set(this.quote()?.giftAmount !== parsed.paise && !!this.quote());
      return;
    }
    this.giftPending = true;
    this.stale.set(true);
    this.giftTimer = setTimeout(() => this.flushGift(), GIFT_DEBOUNCE_MS);
  }

  /** Applies a typed gift at once (blur, or the debounce ending). */
  flushGift(): void {
    this.clearGiftTimer();
    if (!this.giftPending) {
      return;
    }
    const parsed = parseGiftRupees(this.giftText());
    this.giftPending = false;
    if ('paise' in parsed) {
      this.updateChoices({ giftPaise: parsed.paise });
    }
  }

  /** Asks again for the total of the current choices after a failed update. */
  requote(): void {
    this.flushGift();
    this.loadQuote(true);
  }

  private updateChoices(change: Pick<BookingRequest, 'subsidyOptOut' | 'giftPaise'>): void {
    const req = this.request();
    if (!req) {
      return;
    }
    this.draft.setRequest({ ...req, ...change });
    this.loadQuote(true);
  }

  private clearGiftTimer(): void {
    if (this.giftTimer) {
      clearTimeout(this.giftTimer);
      this.giftTimer = null;
    }
  }

  /** @param update keep the current total on screen while the new one is calculated (choice changed). */
  loadQuote(update = false): void {
    const req = this.request();
    if (!req) {
      return;
    }
    this.quoteSub?.unsubscribe(); // only the latest choices matter
    if (update && this.quote()) {
      this.requoting.set(true);
      this.stale.set(true);
    } else {
      this.busy.set(true);
    }
    this.error.set(null);
    this.loadRetryable.set(false);
    this.quoteSub = this.api.quote(req).subscribe({
      next: (q) => {
        this.quote.set(q);
        this.draft.setQuote(q);
        this.busy.set(false);
        this.requoting.set(false);
        this.stale.set(this.giftPending);
      },
      error: (e) => {
        this.requoting.set(false);
        this.fail(e);
        this.loadRetryable.set(isConnectionError(e) || (e instanceof ApiError && e.code === 'RATE_LIMITED'));
        if (e instanceof ApiError && e.code === 'VALIDATION_ERROR' && e.fieldErrors['giftPaise']) {
          this.giftError.set('support.giftInvalid');
        }
      },
    });
  }

  pay(): void {
    const req = this.request();
    if (!req || !this.accepted || !this.quoteCurrent()) {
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
