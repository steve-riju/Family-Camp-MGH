import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { debounceTime, merge } from 'rxjs';

import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { AdminApiService } from '../core/admin-api.service';
import { GiftOfferingFilters, GiftOfferingPage } from '../core/admin.models';
import { ErrorView, errorView } from '../core/error-view';
import { IstPipe, PaisePipe } from '../core/format';
import { GIFT_STATUS_LABEL } from '../core/labels';

type SortKey = 'date' | 'receipt' | 'name' | 'amount' | 'status';

/**
 * V14 standalone gift offerings: made from the website without a booking. Separate from bookings, booking gifts,
 * registration and accommodation money. Only verified payments count as collected.
 */
@Component({
  selector: 'app-gift-offerings-list',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatPaginatorModule, MatProgressBarModule, MatSelectModule, IstPipe, PaisePipe, SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page-header">
      <h1>Standalone gift offerings</h1>
      <a mat-stroked-button [routerLink]="['/admin/reports', 'gifts']"><mat-icon>summarize</mat-icon> Report and export</a>
    </div>
    <p class="muted rv-intro">Gifts made from the website without registering. Gifts added to bookings are part of each
      booking's payment and are shown in the Gift offerings report.</p>

    <form class="bk-filters" [formGroup]="form" (ngSubmit)="$event.preventDefault()">
      <mat-form-field appearance="outline" class="bk-search" subscriptSizing="dynamic">
        <mat-icon matPrefix>search</mat-icon>
        <mat-label>Search</mat-label>
        <input matInput formControlName="q" placeholder="Receipt number, name, email or mobile" autocomplete="off" />
        @if (form.value.q) {
          <button matSuffix mat-icon-button type="button" aria-label="Clear search" (click)="form.controls.q.setValue('')"><mat-icon>close</mat-icon></button>
        }
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Payment status</mat-label>
        <mat-select formControlName="status">
          <mat-option value="">Any status</mat-option>
          @for (s of statuses; track s[0]) { <mat-option [value]="s[0]">{{ s[1] }}</mat-option> }
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Sort by</mat-label>
        <mat-select formControlName="sort">
          <mat-option value="date">Payment date</mat-option>
          <mat-option value="amount">Amount</mat-option>
          <mat-option value="receipt">Receipt number</mat-option>
          <mat-option value="name">Contributor name</mat-option>
          <mat-option value="status">Status</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>From (IST)</mat-label>
        <input matInput type="date" formControlName="from" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>To (IST)</mat-label>
        <input matInput type="date" formControlName="to" />
      </mat-form-field>
      <div class="bk-filters__end">
        <button mat-button type="button" (click)="toggleDirection()" [attr.aria-label]="'Sort ' + (direction() === 'desc' ? 'ascending' : 'descending')">
          <mat-icon>{{ direction() === 'desc' ? 'arrow_downward' : 'arrow_upward' }}</mat-icon>
          {{ direction() === 'desc' ? 'Newest / largest first' : 'Oldest / smallest first' }}
        </button>
        @if (filtered()) { <button mat-button type="button" (click)="reset()">Clear filters</button> }
      </div>
    </form>

    @if (page(); as p) {
      <dl class="go-summary" data-testid="gift-summary">
        <div><dt>Successful</dt><dd>{{ p.summary.successfulCount }}</dd></div>
        <div><dt>Collected</dt><dd>{{ p.summary.collectedPaise | paise }}</dd></div>
        <div><dt>Refunded</dt><dd>{{ p.summary.refundedPaise | paise }}</dd></div>
        <div><dt>Net</dt><dd>{{ p.summary.netPaise | paise }}</dd></div>
      </dl>
    }

    @if (loading() && !page()) {
      <app-skeleton kind="table" [rows]="8" [columns]="6" label="Loading gift offerings…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading gift offerings…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="reload(page()?.page ?? 0)" />
    }

    @if (page(); as p) {
      @if (!p.items.length) {
        @if (filtered()) {
          <app-state-panel kind="no-results" heading="No offerings match" message="Change the search or filters to see other offerings." />
        } @else {
          <app-state-panel kind="empty" icon="volunteer_activism" heading="No standalone gift offerings yet"
            message="Offerings made from the website's “Make a Gift Offering” page will appear here." />
        }
      } @else {
        <div class="bk-table-wrap go-table-wrap" tabindex="0" role="region" aria-label="Gift offerings table (scrolls sideways)">
          <table class="bk-table go-table">
            <thead>
              <tr>
                <th scope="col">Receipt</th><th scope="col">Contributor</th><th scope="col">Email</th>
                <th scope="col">Mobile</th><th scope="col" class="num">Amount</th><th scope="col">Status</th>
                <th scope="col">Payment reference</th><th scope="col">Payment date</th>
              </tr>
            </thead>
            <tbody>
              @for (r of p.items; track r.id) {
                <tr (click)="open(r.id)">
                  <td class="bk-ref"><a [routerLink]="['/admin/gift-offerings', r.id]" (click)="$event.stopPropagation()">{{ r.receiptNumber }}</a></td>
                  <td data-label="Contributor">{{ r.contributorName ?? 'Anonymous' }}</td>
                  <td data-label="Email">{{ r.contributorEmail ?? '—' }}</td>
                  <td data-label="Mobile">{{ r.contributorMobile ?? '—' }}</td>
                  <td class="num">{{ r.amountPaise | paise }}
                    @if (r.refundedPaise > 0) { <span class="muted bk-mobile">refunded {{ r.refundedPaise | paise }}</span> }</td>
                  <td data-label="Status"><span class="chip" [class.chip--ok]="r.status === 'SUCCESSFUL'"
                    [class.chip--wait]="r.status === 'PENDING'" [class.chip--alert]="r.status === 'FAILED'">{{ label(r.status) }}</span></td>
                  <td data-label="Payment reference" class="bd-mono">{{ r.paymentReference ?? '—' }}</td>
                  <td data-label="Payment date">{{ r.paidAt ? (r.paidAt | ist) : '—' }}</td>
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
export class GiftOfferingsListComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly statuses = Object.entries(GIFT_STATUS_LABEL);
  readonly page = signal<GiftOfferingPage | null>(null);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly direction = signal<'asc' | 'desc'>('desc');
  readonly form = new FormGroup({
    q: new FormControl('', { nonNullable: true }),
    status: new FormControl('', { nonNullable: true }),
    sort: new FormControl<SortKey>('date', { nonNullable: true }),
    from: new FormControl('', { nonNullable: true }),
    to: new FormControl('', { nonNullable: true }),
  });
  private size = 25;

  ngOnInit(): void {
    const c = this.form.controls;
    merge(c.q.valueChanges.pipe(debounceTime(350)), c.status.valueChanges, c.sort.valueChanges, c.from.valueChanges,
      c.to.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.reload(0));
    this.reload(0);
  }

  filters(): GiftOfferingFilters {
    const v = this.form.getRawValue();
    return { q: v.q, status: v.status, from: v.from, to: v.to, sort: v.sort, direction: this.direction() };
  }

  filtered(): boolean {
    const v = this.form.getRawValue();
    return !!(v.q || v.status || v.from || v.to);
  }

  reload(page: number): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getGiftOfferings(this.filters(), page, this.size).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.page.set(null);
        this.loadError.set(errorView(e, 'Gift offerings'));
      },
    });
  }

  toggleDirection(): void {
    this.direction.set(this.direction() === 'desc' ? 'asc' : 'desc');
    this.reload(0);
  }

  reset(): void {
    this.form.reset({ q: '', status: '', sort: 'date', from: '', to: '' }, { emitEvent: false });
    this.reload(0);
  }

  onPage(e: PageEvent): void {
    this.size = e.pageSize;
    this.reload(e.pageIndex);
  }

  open(id: number): void {
    void this.router.navigate(['/admin/gift-offerings', id]);
  }

  label(status: string): string {
    return GIFT_STATUS_LABEL[status] ?? status;
  }
}
