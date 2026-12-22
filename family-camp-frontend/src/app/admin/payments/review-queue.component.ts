import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';

import { AdminApiService } from '../core/admin-api.service';
import { ReviewPage } from '../core/admin.models';
import { IstPipe, PaisePipe } from '../core/format';
import { REVIEW_REASON_LABEL, bookingStatusLabel, humanize, reviewReasonLabel } from '../core/labels';

/**
 * Payment review queue (D10, A9b, B3, B4). Open cases are listed oldest first so they are worked in order.
 * Every case is money that has already been received: nothing here is discarded or refunded automatically.
 */
@Component({
  selector: 'app-review-queue',
  standalone: true,
  imports: [FormsModule, RouterLink, MatButtonToggleModule, MatFormFieldModule, MatIconModule, MatPaginatorModule,
    MatProgressBarModule, MatSelectModule, IstPipe, PaisePipe],
  template: `
    <div class="page-header">
      <h1>Payment reviews</h1>
    </div>
    <p class="muted rv-intro">Payments that were received but could not be applied automatically. Refunds are made in the
      Razorpay dashboard or by bank, UPI or cash, then recorded here.</p>

    <div class="rv-filters">
      <mat-button-toggle-group [(ngModel)]="status" (change)="reload(0)" aria-label="Case status" hideSingleSelectionIndicator>
        <mat-button-toggle value="OPEN">{{ openLabel() }}</mat-button-toggle>
        <mat-button-toggle value="RESOLVED">Resolved</mat-button-toggle>
        <mat-button-toggle value="ALL">All</mat-button-toggle>
      </mat-button-toggle-group>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Reason</mat-label>
        <mat-select [(ngModel)]="reason" (selectionChange)="reload(0)">
          <mat-option value="">Any reason</mat-option>
          @for (r of reasons; track r[0]) { <mat-option [value]="r[0]">{{ r[1] }}</mat-option> }
        </mat-select>
      </mat-form-field>
    </div>

    @if (loading()) { <mat-progress-bar mode="indeterminate" /> }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (page(); as p) {
      @if (!p.items.length) {
        <div class="bk-empty">
          <mat-icon aria-hidden="true">task_alt</mat-icon>
          <p>{{ status === 'OPEN' ? 'No payments are waiting for review.' : 'No cases match.' }}</p>
        </div>
      } @else {
        <div class="bk-table-wrap">
          <table class="bk-table">
            <thead>
              <tr>
                <th scope="col">Case</th><th scope="col">Booking</th><th scope="col">Reason</th>
                <th scope="col" class="num">Amount</th><th scope="col">Raised</th><th scope="col">Outcome</th>
              </tr>
            </thead>
            <tbody>
              @for (r of p.items; track r.id) {
                <tr (click)="open(r.id)">
                  <td class="bk-ref"><a [routerLink]="['/admin/payment-reviews', r.id]" (click)="$event.stopPropagation()">#{{ r.id }}</a></td>
                  <td class="bk-lead"><strong>{{ r.bookingReference }}</strong>
                    <span class="muted">{{ r.leadName }} · {{ statusLabel(r.bookingStatus) }}</span></td>
                  <td data-label="Reason"><span class="chip" [class.chip--alert]="r.status === 'OPEN'">{{ reasonLabel(r.reason) }}</span></td>
                  <td class="num">{{ r.amountPaise | paise }}<span class="muted bk-mobile">{{ r.providerPaymentId }}</span></td>
                  <td data-label="Raised">{{ r.createdAt | ist }}</td>
                  <td data-label="Outcome">
                    @if (r.status === 'OPEN') { <span class="chip chip--wait">Open</span> }
                    @else { <span class="chip chip--ok">{{ human(r.resolution) }}</span> }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
        <mat-paginator [length]="p.total" [pageIndex]="p.page" [pageSize]="p.size" [pageSizeOptions]="[25, 50, 100]"
          (page)="onPage($event)" aria-label="Pages" />
      }
    }
  `,
})
export class ReviewQueueComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly router = inject(Router);

  readonly reasons = Object.entries(REVIEW_REASON_LABEL);
  readonly page = signal<ReviewPage | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  status = 'OPEN';
  reason = '';
  private size = 25;

  ngOnInit(): void {
    this.reload(0);
  }

  reload(page: number): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.getReviews(this.status, this.reason, page, this.size).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: () => {
        this.loading.set(false);
        this.error.set('The review queue could not be loaded.');
      },
    });
  }

  onPage(e: PageEvent): void {
    this.size = e.pageSize;
    this.reload(e.pageIndex);
  }

  openLabel(): string {
    const p = this.page();
    return p ? `Open (${p.openCount})` : 'Open';
  }

  open(id: number): void {
    void this.router.navigate(['/admin/payment-reviews', id]);
  }

  reasonLabel(code: string): string {
    return reviewReasonLabel(code);
  }

  statusLabel(code: string): string {
    return bookingStatusLabel(code);
  }

  human(code: string | null): string {
    return humanize(code);
  }
}
