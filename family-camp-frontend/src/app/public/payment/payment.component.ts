import { Component, OnDestroy, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { PulseLoaderComponent } from '../../core/ui/pulse-loader.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { BookingDraftService } from '../core/booking-draft.service';
import { CampStore } from '../core/camp.store';
import { indianMobileValidator } from '../core/indian-mobile';
import { PublicApiService } from '../core/public-api.service';
import { errorKey, unavailableSelections } from '../core/public-errors';
import { CampDatePipe, InrPipe, IstDateTimePipe } from '../core/public-format';
import { Checkout } from '../core/public.models';
import { RazorpayCheckoutService, RazorpaySuccess } from '../core/razorpay-checkout.service';

/**
 * docs/03 §4 step 6: hold countdown, Razorpay Checkout, then "verifying" until the backend decides.
 * The browser callback is only a signal; the result shown always comes from the backend.
 */
@Component({
  selector: 'app-payment',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatCardModule, MatButtonModule, MatFormFieldModule, MatInputModule,
    MatIconModule, TranslateModule, InrPipe, IstDateTimePipe, CampDatePipe, BusyLabelComponent, PulseLoaderComponent,
    SlowNoticeComponent],
  template: `
    <div class="page">
    <h1 class="page-title">{{ 'payment.title' | translate }}</h1>
    @if (verifying()) {
      <app-pulse-loader [label]="'state.verifying' | translate" />
      <p class="notice">{{ 'payment.verifying' | translate }}</p>
      <app-slow-notice [active]="verifying()" [after]="10000">{{ 'state.slowVerify' | translate }}</app-slow-notice>
    } @else if (checkout()) {
      @let c = checkout()!;
      <mat-card class="section-card">
        <mat-card-content>
          <dl class="ref-amount">
            <div><dt>{{ 'common.bookingReference' | translate }}</dt><dd class="pub-ref">{{ c.bookingReference }}</dd></div>
            <div><dt>{{ 'payment.amount' | translate }}</dt><dd class="pub-amount">{{ c.amount | inr }}</dd></div>
          </dl>
          @if (c.inventoryHoldExpiresAt && !submitted()) {
            @if (secondsLeft() > 0) {
              <p class="notice notice--timer" role="timer" aria-live="polite">
                {{ 'payment.holdCountdown' | translate: { time: countdown() } }}<br />
                <span class="muted">{{ 'payment.holdUntil' | translate: { time: (c.inventoryHoldExpiresAt | istDateTime) } }}</span>
              </p>
            } @else {
              <p class="notice notice--final" role="alert">{{ 'payment.holdExpired' | translate }}</p>
            }
          }
          <p class="muted">{{ 'payment.noRoomYet' | translate }}</p>
          @if (submitted()) {
            <section class="pay-guard" role="status">
              <p class="pay-guard__title"><mat-icon aria-hidden="true">hourglass_top</mat-icon>{{ 'state.paySubmittedTitle' | translate }}</p>
              <p>{{ 'state.paySubmittedText' | translate }}</p>
              <p class="muted">{{ 'state.paySubmittedNext' | translate }}</p>
            </section>
          }
          @if (message()) {
            <p class="form-error" role="alert">{{ message()! | translate }}</p>
          }
          @for (u of unavailable(); track u.nightDate + u.type + u.pool) {
            <p class="form-error">• {{ u.nightDate | campDate }} – {{ 'accommodation.pool.' + u.type + '_' + u.pool | translate }}</p>
          }
        </mat-card-content>
        <mat-card-actions class="action-row">
          @if (submitted()) {
            @if (draft.lastVerify()) {
              <button mat-flat-button color="primary" type="button" [disabled]="busy()" (click)="checkStatus()">
                <app-busy [busy]="busy()" [busyText]="'state.checking' | translate"><mat-icon>refresh</mat-icon> {{ 'state.checkStatus' | translate }}</app-busy>
              </button>
            }
            <a mat-stroked-button routerLink="/booking/lookup">{{ 'nav.lookup' | translate }}</a>
          } @else if (canPay()) {
            <button mat-flat-button class="cta" type="button" [disabled]="busy()" (click)="pay(c)">
              <app-busy [busy]="busy()" [busyText]="'state.openingPayment' | translate">{{ 'payment.payNow' | translate: { amount: (c.amount | inr) } }}</app-busy>
            </button>
          } @else if (c.bookingStatus === 'PENDING_PAYMENT') {
            <button mat-flat-button color="primary" type="button" [disabled]="busy()" (click)="retry()">
              <app-busy [busy]="busy()" [busyText]="'state.checking' | translate">{{ 'payment.checkAgain' | translate }}</app-busy>
            </button>
          }
          @if (unavailable().length) {
            <a mat-stroked-button routerLink="/register">{{ 'review.edit' | translate }}</a>
          }
        </mat-card-actions>
      </mat-card>
    } @else {
      <mat-card class="section-card">
        <mat-card-content>
          <p>{{ 'payment.resumeIntro' | translate: { reference: reference() } }}</p>
          <mat-form-field appearance="outline" class="full-width">
            <mat-label>{{ 'register.primaryMobile' | translate }}</mat-label>
            <input matInput [formControl]="mobile" inputmode="tel" maxlength="20" />
            <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
          </mat-form-field>
          @if (message()) {
            <p class="form-error" role="alert">{{ message()! | translate }}</p>
          }
        </mat-card-content>
        <mat-card-actions class="action-row">
          <button mat-flat-button color="primary" type="button" [disabled]="busy()" (click)="retry()">
            <app-busy [busy]="busy()" [busyText]="'state.checking' | translate">{{ 'payment.resume' | translate }}</app-busy>
          </button>
        </mat-card-actions>
      </mat-card>
    }
    </div>
  `,
})
export class PaymentComponent implements OnInit, OnDestroy {
  readonly reference = input.required<string>();

  private readonly api = inject(PublicApiService);
  readonly draft = inject(BookingDraftService);
  private readonly razorpay = inject(RazorpayCheckoutService);
  private readonly router = inject(Router);
  private readonly camp = inject(CampStore).camp;

  readonly checkout = signal<Checkout | null>(null);
  readonly busy = signal(false);
  readonly verifying = signal(false);
  readonly message = signal<string | null>(null);
  readonly unavailable = signal<{ nightDate: string; type: string; pool: string }[]>([]);
  readonly now = signal(Date.now());
  readonly mobile = new FormControl('', [Validators.required, indianMobileValidator]);
  private timer: ReturnType<typeof setInterval> | null = null;

  readonly secondsLeft = computed(() => {
    const expires = this.checkout()?.inventoryHoldExpiresAt;
    return expires ? Math.max(0, Math.floor((Date.parse(expires) - this.now()) / 1000)) : 0;
  });

  readonly countdown = computed(() => {
    const s = this.secondsLeft();
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  });

  /** Razorpay reported a payment for this booking that the backend has not decided: never offer Pay again. */
  readonly submitted = computed(() => this.draft.paymentSubmittedFor() === this.reference());

  readonly canPay = computed(() => {
    const c = this.checkout();
    return !this.submitted() && !!c?.razorpay && c.bookingStatus === 'PENDING_PAYMENT' && (!c.inventoryHoldExpiresAt || this.secondsLeft() > 0);
  });

  ngOnInit(): void {
    const c = this.draft.checkout();
    if (c && c.bookingReference === this.reference()) {
      this.show(c);
    } else if (this.draft.request()?.primaryMobile) {
      this.mobile.setValue(this.draft.request()!.primaryMobile);
    }
    this.timer = setInterval(() => this.now.set(Date.now()), 1000);
  }

  ngOnDestroy(): void {
    if (this.timer) {
      clearInterval(this.timer);
    }
  }

  async pay(c: Checkout): Promise<void> {
    if (!c.razorpay || this.busy() || this.submitted()) {
      return; // double tap, or a payment for this booking is already being confirmed
    }
    this.message.set(null);
    this.busy.set(true);
    try {
      const outcome = await this.razorpay.open({
        keyId: c.razorpay.keyId,
        orderId: c.razorpay.orderId,
        amount: c.amount,
        name: this.camp()?.eventName ?? 'Family Camp 2027',
        description: c.bookingReference,
        mobile: this.draft.request()?.primaryMobile ?? null,
        email: this.draft.request()?.email ?? null,
        holdExpiresAt: c.inventoryHoldExpiresAt,
        onLateSuccess: (response) => this.verifyPayment(c, response),
      });
      if (outcome.kind === 'dismissed') {
        this.busy.set(false);
        this.message.set('payment.notCompleted');
        return;
      }
      if (outcome.kind === 'expired') {
        // The window was closed because the hold ended; the page shows "check availability again" (QA D-01).
        this.busy.set(false);
        this.now.set(Date.now());
        return;
      }
      this.verifyPayment(c, outcome.response);
    } catch {
      this.busy.set(false);
      this.message.set('payment.checkoutUnavailable');
    }
  }

  /** Razorpay reported a payment: block any new payment for this booking and ask the backend to verify it. */
  private verifyPayment(c: Checkout, response: RazorpaySuccess): void {
    this.busy.set(true);
    this.draft.markPaymentSubmitted(c.bookingReference);
    this.verifying.set(true);
    const verifyRequest = {
      bookingReference: c.bookingReference,
      razorpayOrderId: response.razorpay_order_id,
      razorpayPaymentId: response.razorpay_payment_id,
      razorpaySignature: response.razorpay_signature,
    };
    this.draft.lastVerify.set(verifyRequest);
    this.draft.verifyInterrupted.set(false);
    this.api
      .verify(verifyRequest)
      .subscribe({
        next: (v) => {
          this.draft.setVerification(v);
          this.router.navigate(['/booking/confirmation', c.bookingReference]);
        },
        error: (e: unknown) => {
          // Our server or Razorpay unreachable: never report failure and never start a new payment. The webhook
          // and reconciliation still apply the payment; the confirmation page can check again.
          this.draft.verifyInterrupted.set(isConnectionError(e) || (e instanceof ApiError && e.code === 'PAYMENT_PROVIDER_UNAVAILABLE'));
          this.draft.setVerification({
            bookingReference: c.bookingReference,
            bookingStatus: c.bookingStatus,
            paymentStatus: c.paymentStatus,
            result: 'PAYMENT_PENDING',
          });
          if (e instanceof ApiError && e.code === 'PAYMENT_AMOUNT_MISMATCH') {
            this.verifying.set(false);
            this.busy.set(false);
            this.message.set(errorKey(e));
            return;
          }
          this.router.navigate(['/booking/confirmation', c.bookingReference]);
        },
      });
  }

  /** Asks the backend again about the payment already made in this tab (idempotent; never a new payment). */
  checkStatus(): void {
    const req = this.draft.lastVerify();
    if (!req || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    this.api.verify(req).subscribe({
      next: (v) => {
        this.busy.set(false);
        this.draft.verifyInterrupted.set(false);
        this.draft.setVerification(v);
        this.router.navigate(['/booking/confirmation', v.bookingReference]);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        const unreachable = isConnectionError(e) || (e instanceof ApiError && e.code === 'PAYMENT_PROVIDER_UNAVAILABLE');
        this.message.set(unreachable ? 'result.stillUnreachable' : errorKey(e));
      },
    });
  }

  /** New attempt with fresh availability (A8); only while registration is open (B1). */
  retry(): void {
    if (this.busy()) {
      return;
    }
    const mobile = this.draft.request()?.primaryMobile ?? this.mobile.value;
    if (!mobile || (!this.draft.request() && this.mobile.invalid)) {
      this.mobile.markAsTouched();
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    this.unavailable.set([]);
    this.api.retryPayment(this.reference(), mobile).subscribe({
      next: (c) => {
        this.busy.set(false);
        this.draft.setCheckout(c);
        this.show(c);
      },
      error: (e) => {
        this.busy.set(false);
        this.message.set(errorKey(e));
        this.unavailable.set(unavailableSelections(e));
      },
    });
  }

  private show(c: Checkout): void {
    if (c.bookingStatus !== 'PENDING_PAYMENT') {
      this.draft.setVerification({
        bookingReference: c.bookingReference,
        bookingStatus: c.bookingStatus,
        paymentStatus: c.paymentStatus,
        result: c.bookingStatus === 'CONFIRMED' ? 'CONFIRMED' : 'PAYMENT_REVIEW',
      });
      this.router.navigate(['/booking/confirmation', c.bookingReference]);
      return;
    }
    this.checkout.set(c);
  }
}
