import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatRadioModule } from '@angular/material/radio';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatSnackBar } from '@angular/material/snack-bar';
import { RouterLink } from '@angular/router';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { Refund, ResolveReview, ReviewDetail, ReviewResolution } from '../core/admin.models';
import { IstPipe, PaisePipe, applyServerErrors, inputToIstLocal, rupeesToPaise } from '../core/format';
import {
  REFUND_METHODS,
  RESOLUTION_LABEL,
  bookingStatusLabel,
  dayMonth,
  humanize,
  nowIstInput,
  paymentStatusLabel,
  poolLabel,
  reviewReasonLabel,
} from '../core/labels';
import { RefundProcessedDialogComponent } from './money-dialogs.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { WorkStatusComponent } from '../../core/ui/work-status.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { ErrorView, errorView } from '../core/error-view';
import { actionError } from '../core/error-view';
import { Observable } from 'rxjs';

/**
 * One payment review case: what was paid, why it needs a person, live availability for late payments, and the
 * resolutions the server allows. The server re-checks everything (allowed resolution, refund cap, availability
 * under locks), so this form only collects the decision.
 */
@Component({
  selector: 'app-review-detail',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressBarModule, MatRadioModule, MatSelectModule, MatSlideToggleModule, IstPipe, PaisePipe,
    SkeletonComponent, StatePanelComponent, WorkStatusComponent, BusyLabelComponent, SlowNoticeComponent],
  template: `
    <a mat-button routerLink="/admin/payment-reviews" class="bd-back"><mat-icon>arrow_back</mat-icon> Payment reviews</a>
@if (loading() && !c()) {
      <app-skeleton kind="cards" [rows]="3" label="Loading the review case…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading the review case…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    <app-work-status [label]="working()" />
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (c(); as d) {
      <header class="bd-head">
        <div>
          <h1 class="bd-ref">Case #{{ d.id }}</h1>
          <p class="muted">{{ reasonLabel(d.reason) }}, raised {{ d.createdAt | ist }}</p>
        </div>
        <div class="bd-badges">
          @if (d.status === 'OPEN') { <span class="chip chip--wait">Open</span> }
          @else { <span class="chip chip--ok">Resolved: {{ resolutionTitle(d.resolution) }}</span> }
        </div>
      </header>

      @if (d.status === 'RESOLVED') {
        <p class="notice">Resolved by {{ d.resolvedBy }} on {{ d.resolvedAt | ist }}. {{ d.resolutionNote }}</p>
      }

      <div class="bd-grid">
        <section class="dash-card">
          <h2 class="dash-h">Booking</h2>
          <dl class="bd-dl">
            <dt>Reference</dt><dd><a [routerLink]="['/admin/bookings', d.booking.reference]">{{ d.booking.reference }}</a></dd>
            <dt>Lead</dt><dd>{{ d.booking.leadName }} ({{ d.booking.participants }} {{ d.booking.participants === 1 ? 'person' : 'people' }})</dd>
            <dt>Status</dt><dd><span class="pill" [attr.data-state]="d.booking.bookingStatus">{{ statusLabel(d.booking.bookingStatus) }}</span>
              <span class="chip">{{ paymentLabel(d.booking.paymentStatus) }}</span></dd>
            <dt>Payable</dt><dd>{{ d.booking.payablePaise | paise }}</dd>
            <dt>Balance</dt>
            <dd [class.bd-owed]="d.money.balance !== 0">
              @if (d.money.balance > 0) { {{ d.money.balance | paise }} to collect }
              @else if (d.money.balance < 0) { {{ -d.money.balance | paise }} to refund }
              @else { Settled }
            </dd>
          </dl>
        </section>

        <section class="dash-card">
          <h2 class="dash-h">Payment</h2>
          @if (d.payment; as p) {
            <dl class="bd-dl">
              <dt>Amount</dt><dd><strong>{{ p.amountPaise | paise }}</strong> {{ p.currency }}
                @if (p.amountPaise !== p.orderAmountPaise || p.currency !== p.orderCurrency) {
                  <span class="chip chip--alert">Order was {{ p.orderAmountPaise | paise }} {{ p.orderCurrency }}</span> }</dd>
              <dt>Payment id</dt><dd class="bd-mono">{{ p.providerPaymentId }}</dd>
              <dt>Order id</dt><dd class="bd-mono">{{ p.providerOrderId }}</dd>
              <dt>Method</dt><dd>{{ p.method ?? 'Unknown' }}</dd>
              <dt>Received via</dt><dd>{{ human(p.verifiedVia) }}@if (p.capturedAt) {, {{ p.capturedAt | ist }}}</dd>
            </dl>
          } @else { <p class="muted">No Razorpay payment is linked to this case.</p> }
        </section>
      </div>

      @if (d.accommodation.length) {
        <section class="dash-card">
          <h2 class="dash-h">Accommodation requested</h2>
          <p class="muted bd-note">Live availability. Places are only taken if every night below is free when you resolve.</p>
          <ul class="rv-needs">
            @for (n of d.accommodation; track $index) {
              <li [class.rv-short]="!n.sufficient">
                <mat-icon aria-hidden="true">{{ n.sufficient ? 'check_circle' : 'cancel' }}</mat-icon>
                <span>Night of {{ day(n.night) }}: {{ pool(n.accommodationType, n.pool) }}</span>
                <span class="rv-qty">needs {{ n.needed }}, {{ n.available }} free</span>
              </li>
            }
          </ul>
        </section>
      }

      @if (d.refunds.length) {
        <section class="dash-card">
          <h2 class="dash-h">Refunds recorded</h2>
          <ul class="bd-list">
            @for (r of d.refunds; track r.id) {
              <li>
                <span>{{ r.amountPaise | paise }}, {{ human(r.method) }}@if (r.reference) { <span class="bd-mono"> {{ r.reference }}</span> }</span>
                <span class="chip" [class.chip--ok]="r.status === 'PROCESSED'" [class.chip--wait]="r.status === 'PENDING'">{{ r.status === 'PENDING' ? 'To be made' : human(r.status) }}</span>
                @if (r.status === 'PENDING') { <button mat-stroked-button type="button" (click)="markProcessed(r)" [disabled]="!!working()">Mark as made</button> }
                @else if (r.processedAt) { <span class="muted">{{ r.processedAt | ist }}</span> }
              </li>
            }
          </ul>
        </section>
      }

      @if (d.allowedResolutions.length) {
        <section class="dash-card rv-resolve">
          <h2 class="dash-h">Resolve</h2>
          <form [formGroup]="form" (ngSubmit)="resolve(d)">
            <mat-radio-group formControlName="resolution" class="rv-options" aria-label="Resolution">
              @for (r of d.allowedResolutions; track r) {
                <mat-radio-button [value]="r" [disabled]="r === 'ACCOMMODATION_PROVIDED' && !d.accommodationAvailable">
                  <span class="rv-option"><strong>{{ resolutionTitle(r) }}</strong>
                    <span class="muted">{{ resolutionHelp(r) }}</span>
                    @if (r === 'ACCOMMODATION_PROVIDED' && !d.accommodationAvailable) {
                      <span class="rv-short">Not possible now: at least one night is full.</span> }
                  </span>
                </mat-radio-button>
              }
            </mat-radio-group>

            @if (form.value.resolution === 'CONFIRMED_WITHOUT_ACCOMMODATION') {
              <p class="notice">The stay ({{ d.accommodationNetPaise | paise }}) is removed and that amount is recorded as a refund due.</p>
              <mat-slide-toggle formControlName="recordRefundNow">Record the refund now</mat-slide-toggle>
            }

            @if (refundShown()) {
              <div class="form-grid rv-refund">
                <mat-form-field appearance="outline">
                  <mat-label>Refund amount (₹)</mat-label>
                  <input matInput type="number" min="0.01" step="0.01" formControlName="amount" inputmode="decimal"
                    [readonly]="form.value.resolution === 'CONFIRMED_WITHOUT_ACCOMMODATION'" />
                  <mat-hint>@if (form.value.resolution === 'CONFIRMED_WITHOUT_ACCOMMODATION') { Equals the stay amount }
                    @else { Up to {{ d.maxRefundPaise | paise }} }</mat-hint>
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Refund method</mat-label>
                  <mat-select formControlName="method">
                    @for (m of refundMethods; track m) { <mat-option [value]="m">{{ human(m) }}</mat-option> }
                  </mat-select>
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>Refund status</mat-label>
                  <mat-select formControlName="refundStatus">
                    <mat-option value="PENDING">Not made yet</mat-option>
                    <mat-option value="PROCESSED">Already made</mat-option>
                  </mat-select>
                </mat-form-field>
                @if (form.value.refundStatus === 'PROCESSED') {
                  <mat-form-field appearance="outline">
                    <mat-label>Refunded on (IST)</mat-label>
                    <input matInput type="datetime-local" formControlName="processedAt" />
                  </mat-form-field>
                }
                <mat-form-field appearance="outline" class="span-2">
                  <mat-label>Refund reference (optional)</mat-label>
                  <input matInput formControlName="reference" maxlength="100" placeholder="e.g. rfnd_… or UTR number" />
                </mat-form-field>
              </div>
            }

            <mat-form-field appearance="outline" class="full-width">
              <mat-label>Note (recorded in the audit log)</mat-label>
              <textarea matInput formControlName="note" rows="3" maxlength="1000"></textarea>
              @if (form.controls.note.hasError('required')) { <mat-error>A note is required.</mat-error> }
            </mat-form-field>
            @if (formError()) { <p class="form-error" role="alert">{{ formError() }}</p> }
            <div class="bd-actions">
              <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || busy()">
                <app-busy [busy]="busy()" busyText="Resolving case…">Resolve case</app-busy>
              </button>
            </div>
            <app-slow-notice [active]="busy()">Still resolving… please keep this page open. Submitting again is safe: a changed case is refused, never applied twice.</app-slow-notice>
          </form>
        </section>
      }
    }
  `,
})
export class ReviewDetailComponent implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly c = signal<ReviewDetail | null>(null);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly working = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly formError = signal<string | null>(null);
  readonly refundMethods = REFUND_METHODS;

  readonly form = inject(FormBuilder).nonNullable.group({
    resolution: ['' as ReviewResolution | '', Validators.required],
    note: ['', [Validators.required, Validators.maxLength(1000)]],
    recordRefundNow: [false],
    amount: [''],
    method: ['RAZORPAY_DASHBOARD'],
    refundStatus: ['PENDING' as 'PENDING' | 'PROCESSED'],
    processedAt: [nowIstInput()],
    reference: [''],
  });

  private readonly formValue = signal(this.form.getRawValue());
  readonly refundShown = computed(() => {
    const v = this.formValue();
    return v.resolution === 'REFUND_RECORDED' || (v.resolution === 'CONFIRMED_WITHOUT_ACCOMMODATION' && v.recordRefundNow);
  });

  constructor() {
    this.form.valueChanges.subscribe(() => this.formValue.set(this.form.getRawValue()));
    this.form.controls.resolution.valueChanges.subscribe((r) => {
      const d = this.c();
      if (!d) {
        return;
      }
      const paise = r === 'CONFIRMED_WITHOUT_ACCOMMODATION' ? d.accommodationNetPaise : d.maxRefundPaise;
      this.form.controls.amount.setValue((paise / 100).toFixed(2), { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getReview(Number(this.id())).subscribe({
      next: (d) => {
        this.c.set(d);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(e instanceof ApiError && e.status === 404
          ? { kind: 'no-results', heading: 'No review case with this number', message: 'Open the case from the payment review list.', retryable: false }
          : errorView(e, 'The review case'));
      },
    });
  }

  resolve(d: ReviewDetail): void {
    if (this.form.invalid || this.busy()) {
      return;
    }
    const v = this.form.getRawValue();
    let refund: ResolveReview['refund'] = null;
    if (this.refundShown()) {
      const amountPaise = rupeesToPaise(v.amount);
      if (!amountPaise) {
        this.formError.set('Enter a refund amount above zero.');
        return;
      }
      refund = {
        amountPaise,
        method: v.method,
        reference: v.reference.trim() || null,
        status: v.refundStatus,
        processedAt: v.refundStatus === 'PROCESSED' ? inputToIstLocal(v.processedAt) : null,
      };
    }
    this.busy.set(true);
    this.formError.set(null);
    this.api.resolveReview(d.id, { resolution: v.resolution as ReviewResolution, note: v.note.trim(), version: d.version, refund })
      .subscribe({
        next: (updated) => {
          this.busy.set(false);
          this.c.set(updated);
          this.snack.open('Case resolved.', 'OK', { duration: 3000 });
        },
        error: (e: unknown) => {
          this.busy.set(false);
          this.formError.set(e instanceof ApiError && e.code === 'CONCURRENT_MODIFICATION'
            ? 'Someone else changed this case. Reload the page and try again.'
            : actionError(e));
          if (e instanceof ApiError && e.code === 'INVENTORY_UNAVAILABLE') {
            this.load();
          }
        },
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

  reasonLabel(code: string): string {
    return reviewReasonLabel(code);
  }

  resolutionTitle(code: string | null): string {
    return code ? (RESOLUTION_LABEL[code]?.title ?? humanize(code)) : '';
  }

  resolutionHelp(code: string): string {
    return RESOLUTION_LABEL[code]?.help ?? '';
  }

  statusLabel(code: string): string {
    return bookingStatusLabel(code);
  }

  paymentLabel(code: string): string {
    return paymentStatusLabel(code);
  }

  human(code: string | null): string {
    return humanize(code);
  }

  day(iso: string): string {
    return dayMonth(iso);
  }

  pool(type: string, pool: string): string {
    return poolLabel(type, pool);
  }
}
