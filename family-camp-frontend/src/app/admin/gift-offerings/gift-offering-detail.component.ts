import { Component, OnInit, inject, input, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSnackBar } from '@angular/material/snack-bar';
import { RouterLink } from '@angular/router';

import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { AdminApiService } from '../core/admin-api.service';
import { GiftOfferingDetail, GiftRefundInput } from '../core/admin.models';
import { ErrorView, actionError, errorView } from '../core/error-view';
import { IstPipe, PaisePipe, rupeesToPaise } from '../core/format';
import { GIFT_STATUS_LABEL, REFUND_METHODS, humanize } from '../core/labels';

/** Records a refund already paid outside the app (full or partial). Closes with the request body. */
@Component({
  selector: 'app-gift-refund-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, PaisePipe],
  template: `
    <h2 mat-dialog-title>Record a refund</h2>
    <form [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content>
        <p class="dialog-message">Refund the money first (Razorpay dashboard, bank, UPI or cash), then record it here for
          {{ data.receiptNumber }}. Up to {{ data.refundablePaise | paise }} can still be refunded. Nothing is sent to Razorpay.</p>
        <div class="form-grid">
          <mat-form-field appearance="outline">
            <mat-label>Amount (₹)</mat-label>
            <input matInput type="number" min="0.01" step="0.01" formControlName="amount" inputmode="decimal" />
            @if (form.controls.amount.touched && amountInvalid()) { <mat-error>Enter an amount above zero and not more than the refundable amount.</mat-error> }
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>Method</mat-label>
            <mat-select formControlName="method">
              @for (m of methods; track m) { <mat-option [value]="m">{{ human(m) }}</mat-option> }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="span-2">
            <mat-label>Refund reference (optional)</mat-label>
            <input matInput formControlName="reference" maxlength="100" placeholder="e.g. rfnd_… or UTR number" />
          </mat-form-field>
          <mat-form-field appearance="outline" class="span-2">
            <mat-label>Reason (recorded in the audit log)</mat-label>
            <textarea matInput formControlName="reason" rows="2" maxlength="1000"></textarea>
            @if (form.controls.reason.hasError('required')) { <mat-error>A reason is required.</mat-error> }
          </mat-form-field>
        </div>
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || amountInvalid()">Record refund</button>
      </mat-dialog-actions>
    </form>
  `,
})
export class GiftRefundDialogComponent {
  readonly data = inject<GiftOfferingDetail>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<GiftRefundDialogComponent>);
  readonly methods = REFUND_METHODS;
  readonly form = inject(FormBuilder).nonNullable.group({
    amount: [this.data.refundablePaise / 100, Validators.required],
    method: ['RAZORPAY_DASHBOARD', Validators.required],
    reference: [''],
    reason: ['', [Validators.required, Validators.maxLength(1000)]],
  });

  amountInvalid(): boolean {
    const paise = rupeesToPaise(this.form.controls.amount.value);
    return paise === null || paise <= 0 || paise > this.data.refundablePaise;
  }

  human(code: string): string {
    return humanize(code);
  }

  submit(): void {
    const paise = rupeesToPaise(this.form.controls.amount.value);
    if (this.form.invalid || paise === null || this.amountInvalid()) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    this.ref.close({
      version: this.data.version,
      amountPaise: paise,
      method: v.method,
      externalReference: v.reference.trim() || null,
      reason: v.reason.trim(),
    } satisfies GiftRefundInput);
  }
}

/** One standalone gift offering: contributor, Razorpay order/payment, verification, emails and refunds. */
@Component({
  selector: 'app-gift-offering-detail',
  standalone: true,
  imports: [RouterLink, MatButtonModule, MatIconModule, IstPipe, PaisePipe, SkeletonComponent, StatePanelComponent,
    BusyLabelComponent],
  template: `
    <p><a routerLink="/admin/gift-offerings" class="back-link"><span aria-hidden="true">←</span> Standalone gift offerings</a></p>
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    } @else if (!detail()) {
      <app-skeleton kind="cards" [rows]="3" label="Loading gift offering…" />
    }
    @if (detail(); as d) {
      <div class="page-header">
        <h1>{{ d.receiptNumber }}</h1>
        <span class="chip" [class.chip--ok]="d.status === 'SUCCESSFUL'" [class.chip--wait]="d.status === 'PENDING'"
          [class.chip--alert]="d.status === 'FAILED'" data-testid="status">{{ label(d.status) }}</span>
      </div>
      @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
      <div class="bd-grid">
        <section class="dash-card">
          <h2 class="dash-h">Contributor</h2>
          <dl class="bd-dl">
            <dt>Name</dt><dd>{{ d.contributorName ?? 'Anonymous' }}</dd>
            <dt>Mobile</dt><dd>{{ d.contributorMobile ?? 'Not given' }}</dd>
            <dt>Email</dt><dd>{{ d.contributorEmail ?? 'Not given' }}</dd>
            <dt>Created</dt><dd>{{ d.createdAt | ist }}</dd>
          </dl>
        </section>
        <section class="dash-card">
          <h2 class="dash-h">Amount</h2>
          <dl class="bd-dl bd-dl--money">
            <dt>Offering</dt><dd>{{ d.amountPaise | paise }}</dd>
            <dt>Refunded</dt><dd>{{ d.refundedPaise | paise }}</dd>
            <dt>Net</dt><dd><strong>{{ (d.paymentStatus === 'PAID' ? d.amountPaise - d.refundedPaise : 0) | paise }}</strong></dd>
          </dl>
          @if (d.refundablePaise > 0) {
            <button mat-stroked-button type="button" (click)="refund(d)" [disabled]="saving()">
              <app-busy [busy]="saving()" busyText="Recording…"><mat-icon>undo</mat-icon> Record a refund</app-busy>
            </button>
          }
        </section>
      </div>

      <section class="dash-card">
        <h2 class="dash-h">Payment verification</h2>
        <dl class="bd-dl">
          <dt>Payment status</dt><dd>{{ human(d.paymentStatus) }}@if (d.refundStatus !== 'NONE') { <span class="muted">, {{ human(d.refundStatus) }}</span> }</dd>
          <dt>Razorpay order ID</dt><dd class="bd-mono">{{ d.providerOrderId ?? 'Not created' }}</dd>
          <dt>Razorpay payment ID</dt><dd class="bd-mono">{{ d.providerPaymentId ?? '—' }}</dd>
          <dt>Method</dt><dd>{{ d.paymentMethod ? human(d.paymentMethod) : '—' }}</dd>
          <dt>Verified by</dt><dd>{{ d.verifiedVia ? human(d.verifiedVia) : 'Not verified' }}</dd>
          <dt>Verified at</dt><dd>{{ d.paidAt ? (d.paidAt | ist) : '—' }}</dd>
        </dl>
        @if (d.payments.length) {
          <h3 class="dash-h go-sub">Payment attempts</h3>
          <div class="bk-table-wrap">
            <table class="bk-table">
              <thead><tr><th scope="col">Payment</th><th scope="col">Status</th><th scope="col" class="num">Amount</th>
                <th scope="col">First seen via</th><th scope="col">Signature</th><th scope="col">Result</th><th scope="col">When</th></tr></thead>
              <tbody>
                @for (p of d.payments; track p.providerPaymentId) {
                  <tr>
                    <td class="bd-mono">{{ p.providerPaymentId }}</td>
                    <td>{{ human(p.status) }}@if (p.errorDescription) { <span class="muted bk-mobile">{{ p.errorDescription }}</span> }</td>
                    <td class="num">{{ p.amountPaise | paise }}</td>
                    <td>{{ human(p.firstVerifiedVia) }}</td>
                    <td>{{ p.signatureVerified ? 'Verified' : 'Checked with Razorpay' }}</td>
                    <td>{{ p.applicationResult ? human(p.applicationResult) : '—' }}</td>
                    <td>{{ (p.capturedAt ?? p.failedAt ?? p.createdAt) | ist }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        } @else {
          <p class="muted">No payment has been made on this order yet.</p>
        }
      </section>

      <section class="dash-card">
        <h2 class="dash-h">Email receipt</h2>
        @if (d.emails.length) {
          <dl class="bd-dl">
            @for (e of d.emails; track e.createdAt) {
              <dt>{{ human(e.status) }}</dt>
              <dd>Queued {{ e.createdAt | ist }}@if (e.sentAt) {, sent {{ e.sentAt | ist }}}, {{ e.attempts }} attempt(s)
                @if (e.lastError) { <span class="muted bk-mobile">{{ e.lastError }}</span> }</dd>
            }
          </dl>
        } @else {
          <p class="muted">{{ d.contributorEmail ? 'The receipt email is sent after the payment is verified.' : 'No email address was given, so no receipt email is sent.' }}</p>
        }
      </section>

      <section class="dash-card">
        <h2 class="dash-h">Refunds</h2>
        @if (d.refunds.length) {
          <dl class="bd-dl">
            @for (r of d.refunds; track r.id) {
              <dt>{{ r.amountPaise | paise }}</dt>
              <dd>{{ human(r.method) }}@if (r.externalReference) { ({{ r.externalReference }}) }, by {{ r.recordedBy }}, {{ r.recordedAt | ist }}
                <span class="muted bk-mobile">{{ r.reason }}</span></dd>
            }
          </dl>
        } @else {
          <p class="muted">No refunds recorded.</p>
        }
      </section>
    }
  `,
})
export class GiftOfferingDetailComponent implements OnInit {
  readonly id = input.required<string>();

  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly detail = signal<GiftOfferingDetail | null>(null);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getGiftOffering(Number(this.id())).subscribe({
      next: (d) => {
        this.loading.set(false);
        this.detail.set(d);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(e, 'Gift offering'));
      },
    });
  }

  refund(d: GiftOfferingDetail): void {
    this.dialog.open(GiftRefundDialogComponent, { data: d, width: '560px', autoFocus: 'first-tabbable' })
      .afterClosed().subscribe((body?: GiftRefundInput) => {
        if (!body) {
          return;
        }
        this.saving.set(true);
        this.error.set(null);
        this.api.recordGiftRefund(d.id, body).subscribe({
          next: (updated) => {
            this.saving.set(false);
            this.detail.set(updated);
            this.snack.open('Refund recorded.', 'OK', { duration: 5000 });
          },
          error: (e: unknown) => {
            this.saving.set(false);
            this.error.set(actionError(e));
          },
        });
      });
  }

  label(status: string): string {
    return GIFT_STATUS_LABEL[status] ?? humanize(status);
  }

  human(code: string): string {
    return humanize(code);
  }
}
