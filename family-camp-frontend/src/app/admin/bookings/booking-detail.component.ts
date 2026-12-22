import { Component, OnInit, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterLink } from '@angular/router';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { BookingDetail, ContactDetails } from '../core/admin.models';
import { IstPipe, PaisePipe } from '../core/format';
import { bookingStatusLabel, dayMonth, humanize, paymentStatusLabel, poolLabel } from '../core/labels';

/**
 * docs/03 §8 / docs/06 §4 booking detail. Read-only for now: edits, cancellation and refunds come with their own
 * approved workflows (D9, R2). Contact details stay masked until the admin reveals them (audited).
 */
@Component({
  selector: 'app-booking-detail',
  standalone: true,
  imports: [RouterLink, MatButtonModule, MatIconModule, MatProgressBarModule, MatTooltipModule, IstPipe, PaisePipe],
  template: `
    <a mat-button routerLink="/admin/bookings" class="bd-back"><mat-icon>arrow_back</mat-icon> Bookings</a>
    @if (loading()) { <mat-progress-bar mode="indeterminate" /> }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (b(); as d) {
      <header class="bd-head">
        <div>
          <h1 class="bd-ref">{{ d.reference }}</h1>
          <p class="muted">Registered {{ d.createdAt | ist }}@if (d.confirmedAt) {, confirmed {{ d.confirmedAt | ist }}}</p>
        </div>
        <div class="bd-badges">
          <span class="pill" [attr.data-state]="d.bookingStatus">{{ statusLabel(d.bookingStatus) }}</span>
          <span class="chip">Payment: {{ paymentLabel(d.paymentStatus) }}</span>
        </div>
      </header>

      @if (d.bookingStatus === 'PENDING_PAYMENT') {
        <p class="notice">This is an unpaid checkout, not a registration. It is not counted anywhere (A8).</p>
      }
      @for (r of openReviews(); track r.id) {
        <p class="notice notice--final"><strong>Open payment review:</strong> {{ human(r.reason) }} (raised {{ r.createdAt | ist }})</p>
      }

      <div class="bd-grid">
        <section class="dash-card">
          <h2 class="dash-h">Contact</h2>
          <dl class="bd-dl">
            <dt>Mobile</dt><dd>{{ contact()?.primaryMobile ?? d.maskedMobile }}</dd>
            <dt>Alternative</dt><dd>{{ contact() ? (contact()!.additionalMobile ?? 'None') : (d.maskedAdditionalMobile ?? 'None') }}</dd>
            <dt>Email</dt><dd>{{ contact() ? (contact()!.email ?? 'None') : (d.maskedEmail ?? 'None') }}</dd>
            <dt>Language</dt><dd>{{ d.preferredLanguage === 'ta' ? 'Tamil' : 'English' }}</dd>
            <dt>Terms</dt><dd>{{ d.termsVersion ?? 'None' }}@if (d.termsAcceptedAt) { <span class="muted">, accepted {{ d.termsAcceptedAt | ist }}</span> }</dd>
          </dl>
          @if (!contact()) {
            <button mat-stroked-button type="button" (click)="reveal()" [disabled]="revealing()">
              <mat-icon>visibility</mat-icon> Show full contact details
            </button>
            <p class="muted bd-note">Each time contact details are shown, it is recorded in the audit log.</p>
          } @else {
            <div class="bd-actions">
              <a mat-stroked-button [href]="'tel:' + contact()!.primaryMobile"><mat-icon>call</mat-icon> Call</a>
              @if (contact()!.email) { <a mat-stroked-button [href]="'mailto:' + contact()!.email"><mat-icon>mail</mat-icon> Email</a> }
            </div>
          }
        </section>

        <section class="dash-card">
          <h2 class="dash-h">Amounts</h2>
          <dl class="bd-dl bd-dl--money">
            <dt>Registration fees</dt><dd>{{ d.totals.registration | paise }}</dd>
            <dt>Accommodation, gross</dt><dd>{{ d.totals.accommodationGross | paise }}</dd>
            <dt>MGH subsidy</dt><dd>−{{ d.totals.accommodationSubsidy | paise }}</dd>
            <dt class="dash-total">Payable</dt><dd class="dash-total">{{ d.totals.payable | paise }}</dd>
            <dt>Paid by Razorpay</dt><dd>{{ d.financials.captured | paise }}</dd>
            @if (d.financials.manualCollected) { <dt>Collected manually</dt><dd>{{ d.financials.manualCollected | paise }}</dd> }
            @if (d.financials.refunded) { <dt>Refunded</dt><dd>−{{ d.financials.refunded | paise }}</dd> }
            @if (d.bookingStatus !== 'PENDING_PAYMENT') {
              <dt>Balance</dt>
              <dd [class.bd-owed]="d.financials.balance !== 0">
                @if (d.financials.balance > 0) { {{ d.financials.balance | paise }} to collect }
                @else if (d.financials.balance < 0) { {{ -d.financials.balance | paise }} to refund }
                @else { Settled }
              </dd>
            }
          </dl>
          @if (d.totals.revision > 1) { <p class="muted bd-note">Price revision {{ d.totals.revision }} (changed after booking).</p> }
        </section>
      </div>

      <section class="dash-card">
        <h2 class="dash-h">Participants ({{ d.participants.length }})</h2>
        <ul class="bd-people">
          @for (p of d.participants; track $index) {
            <li [class.bd-person--cancelled]="p.status !== 'ACTIVE'">
              <div class="bd-person__head">
                <span class="avatar" aria-hidden="true">{{ p.fullName.charAt(0).toUpperCase() }}</span>
                <div>
                  <strong>{{ p.fullName }}</strong>
                  <span class="muted">{{ p.age }} years, {{ p.ageCategory === 'CHILD' ? 'child' : 'adult' }}, {{ p.gender === 'MALE' ? 'male' : 'female' }}</span>
                  <span class="muted">{{ p.churchName }}, {{ p.place }}</span>
                </div>
                @if (p.status !== 'ACTIVE') { <span class="pill" data-state="CANCELLED">Cancelled</span> }
                @if (p.charge) { <span class="bd-person__amount">{{ p.charge.payable | paise }}</span> }
              </div>
              <dl class="bd-dl">
                <dt>Attending</dt><dd>{{ days(p.attendanceDates) }}</dd>
                <dt>Stay</dt>
                <dd>
                  @if (!p.accommodationType) { No accommodation }
                  @else {
                    <ul class="bd-nights">
                      @for (n of p.nights; track n.night) {
                        <li>
                          <span>Night of {{ day(n.night) }}: {{ pool(n.type, n.pool) }}</span>
                          @if (n.room) { <span class="chip">{{ n.room }}</span> }
                          @else if (n.status === 'CONFIRMED') { <span class="chip chip--wait">Awaiting room</span> }
                          @else { <span class="chip">{{ human(n.status) }}</span> }
                        </li>
                      }
                    </ul>
                  }
                </dd>
                @if (p.accommodationPreference) { <dt>Preference</dt><dd>{{ p.accommodationPreference }}</dd> }
                @if (p.charge && p.accommodationType) {
                  <dt>Charges</dt>
                  <dd class="muted">Registration {{ p.charge.registrationFee | paise }}, stay {{ p.charge.accommodationGross | paise }}
                    less subsidy {{ p.charge.accommodationSubsidy | paise }}</dd>
                }
              </dl>
            </li>
          }
        </ul>
      </section>

      <section class="dash-card">
        <h2 class="dash-h">Payments</h2>
        @if (!d.paymentAttempts.length) { <p class="muted">No payment attempts.</p> }
        @for (a of d.paymentAttempts; track a.attemptNo) {
          <div class="bd-attempt">
            <div class="bd-attempt__head">
              <strong>Attempt {{ a.attemptNo }}</strong>
              <span class="chip">{{ human(a.orderStatus) }}</span>
              <span>{{ a.amount | paise }}</span>
              <span class="muted">{{ a.createdAt | ist }}</span>
            </div>
            @if (a.providerOrderId) { <p class="muted bd-mono">Order {{ a.providerOrderId }}</p> }
            @for (t of a.transactions; track t.providerPaymentId) {
              <p class="bd-txn">
                <span class="bd-mono">{{ t.providerPaymentId }}</span>
                <span class="chip" [class.chip--ok]="t.status === 'CAPTURED'" [class.chip--alert]="t.status === 'FAILED'">{{ human(t.status) }}</span>
                {{ t.amount | paise }}@if (t.method) {, {{ t.method }}}
                @if (t.verifiedVia) { <span class="muted">verified by {{ human(t.verifiedVia) }}</span> }
                @if (t.applicationResult) { <span class="muted">result {{ human(t.applicationResult) }}</span> }
                @if (t.errorCode) { <span class="muted">error {{ t.errorCode }}</span> }
              </p>
            }
          </div>
        }
      </section>

      <div class="bd-grid">
        <section class="dash-card">
          <h2 class="dash-h">Emails</h2>
          @if (!d.emails.length) { <p class="muted">No emails queued (no email address, or not confirmed).</p> }
          <ul class="bd-list">
            @for (e of d.emails; track $index) {
              <li><span>{{ human(e.template) }}</span>
                <span class="chip" [class.chip--ok]="e.status === 'SENT'" [class.chip--alert]="e.status === 'FAILED' || e.status === 'DEAD'">{{ human(e.status) }}</span>
                <span class="muted">{{ (e.sentAt ?? e.createdAt) | ist }}</span></li>
            }
          </ul>
          @if (queuedEmails()) { <p class="muted bd-note">Emails are queued until an email provider is configured.</p> }
        </section>

        <section class="dash-card">
          <h2 class="dash-h">History</h2>
          @if (!d.history.length) { <p class="muted">No admin changes.</p> }
          <ul class="bd-list">
            @for (h of d.history; track $index) {
              <li><span>{{ human(h.action) }}</span><span class="muted">{{ h.actor }}, {{ h.at | ist }}</span>
                @if (h.reason) { <span class="bd-reason">{{ h.reason }}</span> }</li>
            }
          </ul>
        </section>
      </div>
    }
  `,
})
export class BookingDetailComponent implements OnInit {
  readonly reference = input.required<string>();
  private readonly api = inject(AdminApiService);

  readonly b = signal<BookingDetail | null>(null);
  readonly contact = signal<ContactDetails | null>(null);
  readonly loading = signal(false);
  readonly revealing = signal(false);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.loading.set(true);
    this.api.getBooking(this.reference()).subscribe({
      next: (d) => {
        this.b.set(d);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.error.set(e instanceof ApiError && e.status === 404 ? 'No booking with this reference.' : 'The booking could not be loaded.');
      },
    });
  }

  reveal(): void {
    this.revealing.set(true);
    this.api.revealContact(this.reference()).subscribe({
      next: (c) => this.contact.set(c),
      error: () => {
        this.revealing.set(false);
        this.error.set('Contact details could not be shown.');
      },
    });
  }

  openReviews() {
    return (this.b()?.reviewCases ?? []).filter((r) => r.status === 'OPEN');
  }

  queuedEmails(): boolean {
    return (this.b()?.emails ?? []).some((e) => e.status === 'PENDING');
  }

  statusLabel(s: string): string {
    return bookingStatusLabel(s);
  }

  paymentLabel(s: string): string {
    return paymentStatusLabel(s);
  }

  human(code: string | null): string {
    return humanize(code);
  }

  day(iso: string): string {
    return dayMonth(iso);
  }

  days(list: string[]): string {
    return list.length ? list.map(dayMonth).join(', ') : 'No days selected';
  }

  pool(type: string, pool: string): string {
    return poolLabel(type, pool);
  }
}
