import { DOCUMENT } from '@angular/common';
import { Component, OnInit, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { PulseLoaderComponent } from '../../core/ui/pulse-loader.component';
import { CampStore } from '../core/camp.store';
import { GiftOfferingService } from '../core/gift-offering.service';
import { PublicApiService } from '../core/public-api.service';
import { errorKey } from '../core/public-errors';
import { InrPipe, IstDateTimePipe } from '../core/public-format';
import { GiftOffering } from '../core/public.models';

/**
 * Receipt / status page of a standalone gift offering. Everything shown comes from the backend's persisted record;
 * the receipt appears only after verified success. Refreshing reads the same record and never starts a payment.
 * The link secret is in the URL fragment (#t=…), which browsers never send to a server.
 */
@Component({
  selector: 'app-gift-receipt',
  standalone: true,
  imports: [RouterLink, MatCardModule, MatButtonModule, MatIconModule, TranslateModule, InrPipe, IstDateTimePipe,
    BusyLabelComponent, PulseLoaderComponent],
  template: `
    <div class="page gift">
      @if (loading() && !offering()) {
        <app-pulse-loader [label]="'giftOffering.loading' | translate" />
      } @else if (notFound()) {
        <h1 class="page-title">{{ 'giftOffering.notFoundTitle' | translate }}</h1>
        <p>{{ 'giftOffering.notFound' | translate }}</p>
        <p class="action-row"><a mat-flat-button class="cta" routerLink="/gift-offering">{{ 'giftOffering.makeAnother' | translate }}</a></p>
      } @else if (offering()) {
        @let o = offering()!;
        @if (o.receipt; as r) {
          <div class="gift__thanks pub-no-print" role="status">
            <mat-icon aria-hidden="true">volunteer_activism</mat-icon>
            <h1 class="page-title">{{ 'giftOffering.thanksTitle' | translate }}</h1>
            <p>{{ 'giftOffering.thanksText' | translate: { event: r.eventName } }}</p>
          </div>
          <article class="gift-receipt" data-testid="receipt" [attr.aria-label]="'giftOffering.receiptTitle' | translate">
            <header class="gift-receipt__head">
              <span class="gift-receipt__event">{{ r.eventName }}</span>
              <span class="gift-receipt__title">{{ 'giftOffering.receiptTitle' | translate }}</span>
              <span class="gift-receipt__host">{{ 'home.host' | translate }}</span>
            </header>
            <p class="gift-receipt__amount">
              <span>{{ 'giftOffering.amountReceived' | translate }}</span>
              <b data-testid="receipt-amount">{{ r.amountPaise | inr }}</b>
            </p>
            <dl class="gift-receipt__facts">
              <div><dt>{{ 'giftOffering.receiptNumber' | translate }}</dt><dd class="pub-ref">{{ r.receiptNumber }}</dd></div>
              @if (r.contributorName) { <div><dt>{{ 'giftOffering.name' | translate }}</dt><dd>{{ r.contributorName }}</dd></div> }
              @if (r.contributorMobile) { <div><dt>{{ 'giftOffering.mobile' | translate }}</dt><dd>{{ r.contributorMobile }}</dd></div> }
              @if (r.contributorEmail) { <div><dt>{{ 'giftOffering.email' | translate }}</dt><dd>{{ r.contributorEmail }}</dd></div> }
              <div><dt>{{ 'giftOffering.paidAt' | translate }}</dt><dd>{{ r.paidAt | istDateTime }}</dd></div>
              <div><dt>{{ 'giftOffering.paymentStatus' | translate }}</dt>
                <dd><span class="pill" data-state="OPEN">{{ 'giftOffering.status.SUCCESSFUL' | translate }}</span></dd></div>
              <div><dt>{{ 'giftOffering.paymentReference' | translate }}</dt><dd class="gift-receipt__ref">{{ r.paymentReference }}</dd></div>
              @if (r.refundedPaise > 0) {
                <div><dt>{{ 'giftOffering.refunded' | translate }}</dt><dd>{{ r.refundedPaise | inr }}</dd></div>
              }
            </dl>
            <blockquote class="gift-receipt__verse">
              <p>{{ 'giftOffering.verse' | translate }}</p>
              <cite>{{ 'giftOffering.verseRef' | translate }}</cite>
            </blockquote>
            <p class="gift-receipt__thanks">{{ 'giftOffering.receiptThanks' | translate }}</p>
          </article>
          @if (r.contributorEmail) { <p class="fine pub-no-print">{{ 'giftOffering.emailSent' | translate }}</p> }
          <p class="action-row pub-no-print">
            <button mat-flat-button color="primary" type="button" (click)="print()"><mat-icon>print</mat-icon> {{ 'giftOffering.print' | translate }}</button>
            <a mat-stroked-button routerLink="/">{{ 'giftOffering.home' | translate }}</a>
          </p>
        } @else {
          <h1 class="page-title">{{ 'giftOffering.statusTitle.' + o.status | translate }}</h1>
          <mat-card class="section-card">
            <mat-card-content>
              <dl class="ref-amount">
                <div><dt>{{ 'giftOffering.receiptNumber' | translate }}</dt><dd class="pub-ref">{{ o.receiptNumber }}</dd></div>
                <div><dt>{{ 'giftOffering.summaryLabel' | translate }}</dt><dd class="pub-amount">{{ o.amountPaise | inr }}</dd></div>
              </dl>
              <p class="notice" [class.notice--final]="o.status === 'REFUNDED'" role="status" data-testid="status-text">
                {{ 'giftOffering.statusText.' + o.status | translate }}
              </p>
              @if (message()) { <p class="form-error" role="alert">{{ message()! | translate }}</p> }
            </mat-card-content>
            <mat-card-actions class="action-row">
              @if (o.status === 'PENDING') {
                <button mat-flat-button color="primary" type="button" [disabled]="busy()" (click)="check()" data-testid="check">
                  <app-busy [busy]="busy()" [busyText]="'state.checking' | translate"><mat-icon>refresh</mat-icon> {{ 'state.checkStatus' | translate }}</app-busy>
                </button>
              }
              @if (o.razorpay && o.status !== 'PENDING') {
                <button mat-flat-button class="cta" type="button" [disabled]="busy()" (click)="pay(o)" data-testid="retry">
                  <app-busy [busy]="busy()" [busyText]="'state.openingPayment' | translate">{{ 'giftOffering.tryAgain' | translate: { amount: (o.amountPaise | inr) } }}</app-busy>
                </button>
              }
              @if (o.razorpay && o.status === 'PENDING') {
                <button mat-stroked-button type="button" [disabled]="busy()" (click)="pay(o)" data-testid="complete">{{ 'giftOffering.completePayment' | translate }}</button>
              }
              <a mat-stroked-button routerLink="/">{{ 'giftOffering.home' | translate }}</a>
            </mat-card-actions>
          </mat-card>
        }
      } @else if (message()) {
        <p class="form-error" role="alert">{{ message()! | translate }}</p>
        <button mat-flat-button color="primary" type="button" (click)="load(false)">{{ 'giftOffering.retry' | translate }}</button>
      }
    </div>
  `,
})
export class GiftReceiptComponent implements OnInit {
  readonly receipt = input.required<string>();

  private readonly api = inject(PublicApiService);
  private readonly gifts = inject(GiftOfferingService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);
  private readonly camp = inject(CampStore).camp;

  readonly offering = signal<GiftOffering | null>(null);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly notFound = signal(false);
  readonly message = signal<string | null>(null);
  private token = '';


  ngOnInit(): void {
    this.token = new URLSearchParams(this.route.snapshot.fragment ?? '').get('t') ?? '';
    const passed = this.router.getCurrentNavigation()?.extras.state?.['offering'] as GiftOffering | undefined
      ?? (this.document.defaultView?.history.state?.offering as GiftOffering | undefined);
    if (passed && passed.receiptNumber === this.receipt() && passed.accessToken === this.token && passed.status !== 'PENDING') {
      this.offering.set(passed);
      return;
    }
    // Pending (e.g. our server was briefly unreachable after Razorpay): ask the backend to check with Razorpay.
    this.load(passed?.status === 'PENDING');
  }

  load(refresh: boolean): void {
    if (!this.token) {
      this.notFound.set(true);
      return;
    }
    this.loading.set(true);
    this.message.set(null);
    this.api.giftOfferingStatus(this.receipt(), this.token, refresh).subscribe({
      next: (o) => {
        this.loading.set(false);
        this.offering.set(o);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        if (e instanceof ApiError && e.code === 'NOT_FOUND') {
          this.notFound.set(true);
          return;
        }
        this.message.set(isConnectionError(e) ? 'giftOffering.stillChecking' : errorKey(e));
      },
    });
  }

  /** Safe status check: the backend asks Razorpay; never a new payment. */
  check(): void {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    this.api.giftOfferingStatus(this.receipt(), this.token, true).subscribe({
      next: (o) => {
        this.busy.set(false);
        this.offering.set(o);
        if (o.status === 'PENDING') {
          this.message.set('giftOffering.stillPending');
        }
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.message.set(isConnectionError(e) ? 'giftOffering.stillChecking' : errorKey(e));
      },
    });
  }

  async pay(o: GiftOffering): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.message.set(null);
    const r = await this.gifts.pay(o, this.camp()?.eventName ?? 'Family Camp 2027', o.receiptNumber,
      { mobile: null, email: null });
    this.busy.set(false);
    switch (r.kind) {
      case 'answered':
        this.offering.set(r.offering);
        if (r.offering.status === 'SUCCESSFUL') {
          this.gifts.forgetKey();
        }
        return;
      case 'unconfirmed':
        this.offering.set({ ...o, status: 'PENDING' });
        this.message.set('giftOffering.stillChecking');
        return;
      case 'dismissed':
        this.message.set('giftOffering.notCompleted');
        return;
      case 'rejected':
        this.message.set(errorKey(r.error));
        return;
      case 'checkoutUnavailable':
        this.message.set('payment.checkoutUnavailable');
        return;
    }
  }

  print(): void {
    this.document.defaultView?.print();
  }
}
