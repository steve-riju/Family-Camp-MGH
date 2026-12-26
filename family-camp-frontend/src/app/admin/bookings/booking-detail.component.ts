import { Component, OnInit, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatSnackBar } from '@angular/material/snack-bar';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { BookingDetail, ChangeResult, ContactDetails, DuplicateWarning, ManualCollectionInput, Modification, Refund, RefundInput } from '../core/admin.models';
import { IstPipe, PaisePipe, applyServerErrors, formatPaise } from '../core/format';
import { ReasonDialogComponent, ReasonDialogData } from '../core/reason-dialog.component';
import { ChangeRefundDialogComponent, ManualCollectionDialogComponent, RefundProcessedDialogComponent } from '../payments/money-dialogs.component';
import { CancelBookingDialogComponent } from './cancel-booking-dialog.component';
import { bookingStatusLabel, dayMonth, humanize, paymentStatusLabel, poolLabel } from '../core/labels';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { WorkStatusComponent } from '../../core/ui/work-status.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { ErrorView, errorView } from '../core/error-view';
import { actionError } from '../core/error-view';
import { Observable } from 'rxjs';

/**
 * docs/03 §8 / docs/06 §4 booking detail, with D9 edit and cancel entry points and the recorded differences
 * (settled by a linked collection or refund record, or waived). Manual collections here (A12). Contact details stay masked until the
 * admin reveals them (audited).
 */
@Component({
  selector: 'app-booking-detail',
  standalone: true,
  imports: [RouterLink, MatButtonModule, MatIconModule, MatProgressBarModule, MatTooltipModule, IstPipe, PaisePipe,
    SkeletonComponent, StatePanelComponent, WorkStatusComponent, BusyLabelComponent],
  template: `
    <a mat-button routerLink="/admin/bookings" class="bd-back"><mat-icon>arrow_back</mat-icon> Bookings</a>
@if (loading() && !b()) {
      <app-skeleton kind="cards" [rows]="3" label="Loading the booking…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading the booking…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    <app-work-status [label]="working()" />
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
      @if (d.bookingStatus === 'CONFIRMED') {
        <div class="bd-actions bd-change-actions">
          <a mat-flat-button color="primary" [routerLink]="['/admin/bookings', d.reference, 'edit']"><mat-icon>edit</mat-icon> Edit booking</a>
          <button mat-stroked-button type="button" (click)="cancel(d)" [disabled]="!!working()"><mat-icon>event_busy</mat-icon> Cancel…</button>
        </div>
      }

      @if (d.bookingStatus === 'PENDING_PAYMENT') {
        <p class="notice">This is an unpaid checkout, not a registration. It is not counted anywhere (A8).</p>
      }
      @if (d.duplicates.length) {
        <p class="notice notice--timer">Some participants may already be registered in another booking. Check them below.
          Nothing is merged automatically.</p>
      }
      @for (r of openReviews(); track r.id) {
        <p class="notice notice--final"><strong>Open payment review:</strong> {{ human(r.reason) }} (raised {{ r.createdAt | ist }}).
          <a [routerLink]="['/admin/payment-reviews', r.id]">Review it</a></p>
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
              <app-busy [busy]="revealing()" busyText="Loading contact details…"><mat-icon>visibility</mat-icon> Show full contact details</app-busy>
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
            <dt>Subsidy preference</dt>
            <dd>@if (d.totals.accommodationGross === 0) { No accommodation } @else if (d.totals.subsidyOptOut) { Full amount (no MGH subsidy) } @else { Subsidised }</dd>
            <dt>Registration fees</dt><dd>{{ d.totals.registration | paise }}</dd>
            <dt>Accommodation, gross</dt><dd>{{ d.totals.accommodationGross | paise }}</dd>
            <dt>MGH subsidy</dt><dd>−{{ d.totals.accommodationSubsidy | paise }}</dd>
            <dt>Subsidy waived</dt><dd>{{ d.totals.subsidyWaived | paise }}</dd>
            <dt>Accommodation, final</dt><dd>{{ d.totals.accommodationNet | paise }}</dd>
            <dt>Gift offering</dt><dd>{{ d.totals.gift | paise }}</dd>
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
            <li [id]="'p-' + p.id" [class.bd-person--cancelled]="p.status !== 'ACTIVE'" [class.bd-person--target]="target() === 'p-' + p.id">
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
              @for (w of duplicatesOf(p.id); track w.otherParticipantId) {
                <div class="bd-dup" role="note">
                  <mat-icon aria-hidden="true">content_copy</mat-icon>
                  <span>Possible duplicate: <strong>{{ w.otherName }}</strong>, {{ w.otherAge }} years, {{ w.otherChurch }}, {{ w.otherPlace }}
                    in <a [routerLink]="['/admin/bookings', w.otherReference]">{{ w.otherReference }}</a> ({{ statusLabel(w.otherBookingStatus) }})</span>
                  <button mat-button type="button" (click)="notDuplicate(w)" [disabled]="!!working()">Not a duplicate</button>
                </div>
              }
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

      @if (d.modifications.length) {
        <section class="dash-card">
          <h2 class="dash-h">Changes by admins</h2>
          <ul class="bd-list">
            @for (m of d.modifications; track m.id) {
              <li class="bd-mod">
                <span><strong>{{ modLabel(m.type) }}</strong> <span class="muted">by {{ m.modifiedBy }}, {{ m.createdAt | ist }}</span></span>
                <span class="bd-reason">{{ m.reason }}</span>
                <span>{{ m.previousPayable | paise }} → {{ m.revisedPayable | paise }}
                  @if (m.difference > 0) { (+{{ m.difference | paise }}) } @else if (m.difference < 0) { (−{{ -m.difference | paise }}) }</span>
                <span class="chip" [class.chip--ok]="m.settlementStatus === 'SETTLED' || m.settlementStatus === 'NOT_REQUIRED'"
                  [class.chip--wait]="m.outstanding > 0">{{ settlementLabel(m) }}</span>
                @if (m.settlementNote && m.settlementStatus !== 'NOT_REQUIRED') { <span class="muted">{{ m.settlementNote }}</span> }
                @if (m.outstanding > 0) {
                  <span class="bd-actions">
                    @if (m.settlementStatus === 'PENDING_COLLECTION') {
                      <button mat-stroked-button type="button" (click)="collectFor(d.reference, m)" [disabled]="!!working()">Record collection</button>
                    } @else {
                      <button mat-stroked-button type="button" (click)="refundFor(d.reference, m)" [disabled]="!!working()">Record refund</button>
                    }
                    <button mat-button type="button" (click)="waive(m)" [disabled]="!!working()">Waive</button>
                  </span>
                }
              </li>
            }
          </ul>
          <p class="muted bd-note">Differences are never charged or refunded automatically. Record money collected or refunded
            against the change, or waive the rest with a reason.</p>
        </section>
      }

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

      <section class="dash-card">
        <div class="bd-section-head">
          <h2 class="dash-h">Refunds and manual collections</h2>
          @if (d.bookingStatus === 'CONFIRMED' || d.bookingStatus === 'PAYMENT_REVIEW') {
            <button mat-stroked-button type="button" (click)="recordCollection(d.reference)" [disabled]="!!working()"><mat-icon>add</mat-icon> Record collection</button>
          }
        </div>
        @if (!d.refunds.length && !d.manualCollections.length) { <p class="muted">None recorded.</p> }
        <ul class="bd-list">
          @for (m of d.manualCollections; track m.id) {
            <li><span>Collected {{ m.amountPaise | paise }}, {{ human(m.method) }}@if (m.reference) { <span class="bd-mono"> {{ m.reference }}</span> }</span>
              <span class="muted">{{ m.receivedAt | ist }}, recorded by {{ m.recordedBy }}</span>
              @if (m.note) { <span class="bd-reason">{{ m.note }}</span> }</li>
          }
          @for (r of d.refunds; track r.id) {
            <li><span>Refund {{ r.amountPaise | paise }}, {{ human(r.method) }}@if (r.reference) { <span class="bd-mono"> {{ r.reference }}</span> }</span>
              <span class="chip" [class.chip--ok]="r.status === 'PROCESSED'" [class.chip--wait]="r.status === 'PENDING'">{{ r.status === 'PENDING' ? 'To be made' : human(r.status) }}</span>
              @if (r.status === 'PENDING') { <button mat-stroked-button type="button" (click)="markProcessed(r)" [disabled]="!!working()">Mark as made</button> }
              @else if (r.processedAt) { <span class="muted">{{ r.processedAt | ist }}</span> }
              <span class="bd-reason">{{ r.reason }}</span></li>
          }
        </ul>
        <p class="muted bd-note">Refunds are made in the Razorpay dashboard or by bank, UPI or cash and recorded here. Razorpay records are never changed.</p>
      </section>

      <div class="bd-grid">
        <section class="dash-card">
          <h2 class="dash-h">Emails</h2>
          @if (!d.emails.length) { <p class="muted">No emails queued (no email address, or not confirmed).</p> }
          <ul class="bd-list">
            @for (e of d.emails; track $index) {
              <li><span>{{ human(e.template) }}</span>
                <span class="chip" [class.chip--ok]="e.status === 'SENT'" [class.chip--alert]="e.status === 'FAILED' || e.status === 'DEAD'">{{ human(e.status) }}</span>
                <span class="muted">{{ (e.sentAt ?? e.createdAt) | ist }}</span>
                @if (e.lastError) { <small class="bd-email-error">{{ e.lastError }}</small> }
                @if (e.status === 'FAILED' || e.status === 'DEAD') {
                  <button mat-button type="button" (click)="retryEmail(e.id)" [disabled]="!!working()">Retry</button>
                }</li>
            }
          </ul>
          @if (queuedEmails()) { <p class="muted bd-note">Queued emails are sent within a minute once email sending is set up.</p> }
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
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);
  /** "p-<participantId>" when opened from participant search. */
  readonly target = signal(inject(ActivatedRoute).snapshot.fragment);

  readonly b = signal<BookingDetail | null>(null);
  readonly contact = signal<ContactDetails | null>(null);
  readonly loading = signal(false);
  readonly revealing = signal(false);
  readonly error = signal<string | null>(null);
  readonly loadError = signal<ErrorView | null>(null);
  /** Label of the save in progress (null when idle). */
  readonly working = signal<string | null>(null);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getBooking(this.reference()).subscribe({
      next: (d) => {
        this.b.set(d);
        this.loading.set(false);
        const id = this.target();
        if (id) {
          // Opened from participant search: bring that person into view once rendered.
          setTimeout(() => document.getElementById(id)?.scrollIntoView({ block: 'center' }));
        }
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(e instanceof ApiError && e.status === 404
          ? { kind: 'no-results', heading: 'No booking with this reference', message: 'Check the reference, or search for the family in the bookings list.', retryable: false }
          : errorView(e, 'The booking'));
      },
    });
  }

  reveal(): void {
    this.revealing.set(true);
    this.api.revealContact(this.reference()).subscribe({
      next: (c) => this.contact.set(c),
      error: (e: unknown) => {
        this.revealing.set(false);
        this.error.set(`Contact details could not be shown. ${actionError(e)}`);
      },
    });
  }

  recordCollection(reference: string): void {
    this.dialog.open(ManualCollectionDialogComponent, { data: reference, width: '560px', maxWidth: '95vw' }).afterClosed()
      .subscribe((body?: ManualCollectionInput) => {
        if (body) {
          this.save('Recording collection…', this.api.recordManualCollection(reference, body), 'Collection recorded.');
        }
      });
  }

  markProcessed(r: Refund): void {
    this.dialog.open(RefundProcessedDialogComponent, { data: r, width: '480px', maxWidth: '95vw' }).afterClosed()
      .subscribe((body) => {
        if (body) {
          this.save('Marking refund as made…', this.api.markRefundProcessed(r.id, body), 'Refund marked as made.');
        }
      });
  }

  cancel(d: BookingDetail): void {
    this.dialog.open(CancelBookingDialogComponent, { data: d, width: '560px', maxWidth: '95vw' }).afterClosed()
      .subscribe((r?: ChangeResult) => {
        if (r) {
          this.snack.open(r.difference < 0 ? 'Cancelled. Refund to settle recorded.' : 'Cancelled.', 'OK', { duration: 5000 });
          this.load();
        }
      });
  }

  collectFor(reference: string, m: Modification): void {
    this.dialog.open(ManualCollectionDialogComponent, {
      data: { reference, modificationId: m.id, amountPaise: m.outstanding }, width: '560px', maxWidth: '95vw',
    }).afterClosed().subscribe((body?: ManualCollectionInput) => {
      if (body) {
        this.save('Recording collection…', this.api.recordManualCollection(reference, body), 'Collection recorded.');
      }
    });
  }

  refundFor(reference: string, m: Modification): void {
    this.dialog.open(ChangeRefundDialogComponent, {
      data: { reference, modificationId: m.id, amountPaise: m.outstanding }, width: '560px', maxWidth: '95vw',
    }).afterClosed().subscribe((body?: { modificationId: number; refund: RefundInput; reason: string }) => {
      if (body) {
        this.save('Recording refund…', this.api.recordChangeRefund(reference, body), 'Refund recorded.');
      }
    });
  }

  waive(m: Modification): void {
    const data: ReasonDialogData = {
      title: 'Waive the difference',
      message: `${formatPaise(m.outstanding)} will no longer be ${m.settlementStatus === 'PENDING_COLLECTION' ? 'collected' : 'refunded'}.`,
      confirmLabel: 'Waive', requireReason: true,
    };
    this.dialog.open(ReasonDialogComponent, { data, width: '480px', maxWidth: '95vw' }).afterClosed().subscribe((reason?: string) => {
      if (reason) {
        this.save('Waiving the difference…', this.api.waiveDifference(m.id, { version: m.version, reason }), 'Difference waived.');
      }
    });
  }

  duplicatesOf(participantId: number): DuplicateWarning[] {
    return (this.b()?.duplicates ?? []).filter((w) => w.participantId === participantId);
  }

  notDuplicate(w: DuplicateWarning): void {
    const data: ReasonDialogData = {
      title: 'Not a duplicate',
      message: `${w.participantName} and ${w.otherName} (${w.otherReference}) are different people. The warning stops for this pair.`,
      confirmLabel: 'Mark as not a duplicate', requireReason: true,
    };
    this.dialog.open(ReasonDialogComponent, { data, width: '480px', maxWidth: '95vw' }).afterClosed().subscribe((reason?: string) => {
      if (reason) {
        this.save('Saving…', this.api.dismissDuplicate({ participantId: w.participantId, otherParticipantId: w.otherParticipantId, reason }),
          'Marked as not a duplicate.');
      }
    });
  }


  /**
   * Runs a save chosen in a dialog: one at a time, visible while it runs, success only after the server
   * confirmed it. Failures say whether anything was saved (actionError) and stay visible in a snackbar.
   */
  private save(label: string, request: Observable<unknown>, doneMessage: string): void {
    if (this.working()) {
      return;
    }
    this.working.set(label);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.working.set(null);
        this.snack.open(doneMessage, 'OK', { duration: 3000 });
        this.load();
      },
      error: (e: unknown) => {
        this.working.set(null);
        const message = actionError(e);
        this.error.set(message);
        this.snack.open(message, 'OK', { duration: 8000 });
      },
    });
  }

  modLabel(type: Modification['type']): string {
    return { EDIT: 'Booking edited', CANCEL_PARTICIPANTS: 'Participants cancelled', CANCEL_BOOKING: 'Booking cancelled',
      PAYMENT_REVIEW_RESOLUTION: 'Payment review resolved' }[type];
  }

  settlementLabel(m: Modification): string {
    switch (m.settlementStatus) {
      case 'NOT_REQUIRED': return 'No difference';
      case 'PENDING_COLLECTION': return `${formatPaise(m.outstanding)} to collect`;
      case 'PENDING_REFUND': return `${formatPaise(m.outstanding)} to refund`;
      case 'SETTLED': return 'Settled';
      default: return 'Waived';
    }
  }

  openReviews() {
    return (this.b()?.reviewCases ?? []).filter((r) => r.status === 'OPEN');
  }

  retryEmail(id: number): void {
    this.save('Queueing the email again…', this.api.retryEmail(this.reference(), id), 'Email queued again.');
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
