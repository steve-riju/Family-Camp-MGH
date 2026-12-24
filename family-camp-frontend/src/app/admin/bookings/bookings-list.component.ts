import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { debounceTime, distinctUntilChanged, merge, Subscription } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { AdminBookingStatus, BookingFilters, BookingPage } from '../core/admin.models';
import { IstPipe, PaisePipe } from '../core/format';
import { bookingStatusLabel, paymentStatusLabel } from '../core/labels';
import { ExportDialogComponent } from './export-dialog.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';

const PAGE_SIZES = [25, 50, 100];

/**
 * docs/06 §4 booking list. Filters live in the URL (shareable, survive back navigation) and are sent unchanged to
 * the Excel export. Unpaid checkouts are hidden unless asked for (B2); mobiles are masked by the backend.
 */
@Component({
  selector: 'app-bookings-list',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatPaginatorModule, MatProgressBarModule, MatSelectModule, MatSlideToggleModule, IstPipe, PaisePipe,
    SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page-header">
      <h1>Bookings</h1>
      <button mat-stroked-button type="button" (click)="openExport()" [disabled]="!page()?.total">
        <mat-icon>download</mat-icon> Export to Excel
      </button>
    </div>

    <form class="bk-filters" [formGroup]="form" (ngSubmit)="$event.preventDefault()">
      <mat-form-field appearance="outline" class="bk-search" subscriptSizing="dynamic">
        <mat-icon matPrefix>search</mat-icon>
        <mat-label>Search</mat-label>
        <input matInput formControlName="q" placeholder="Reference, name, church, place or mobile" autocomplete="off" />
        @if (form.value.q) {
          <button matSuffix mat-icon-button type="button" aria-label="Clear search" (click)="form.controls.q.setValue('')"><mat-icon>close</mat-icon></button>
        }
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Booking status</mat-label>
        <mat-select formControlName="status">
          <mat-option value="">All registered</mat-option>
          <mat-option value="CONFIRMED">Confirmed</mat-option>
          <mat-option value="PAYMENT_REVIEW">Payment review</mat-option>
          <mat-option value="CANCELLED">Cancelled</mat-option>
          <mat-option value="PENDING_PAYMENT">Unpaid checkouts only</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Accommodation</mat-label>
        <mat-select formControlName="accommodation">
          <mat-option value="">Any or none</mat-option>
          <mat-option value="ANY">Needs accommodation</mat-option>
          <mat-option value="BED">Bed</mat-option>
          <mat-option value="MAT">Floor mat</mat-option>
          <mat-option value="NONE">No accommodation</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Night</mat-label>
        <mat-select formControlName="night">
          <mat-option value="">Either night</mat-option>
          <mat-option value="2027-01-15">15 Jan</mat-option>
          <mat-option value="2027-01-16">16 Jan</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Registered from</mat-label>
        <input matInput type="date" formControlName="createdFrom" />
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Registered to</mat-label>
        <input matInput type="date" formControlName="createdTo" />
      </mat-form-field>
      <div class="bk-filters__end">
        @if (form.value.status !== 'PENDING_PAYMENT') {
          <mat-slide-toggle formControlName="includeUnpaid">Show unpaid checkouts</mat-slide-toggle>
        }
        @if (filtered()) { <button mat-button type="button" (click)="reset()">Clear filters</button> }
      </div>
    </form>

    @if (loading() && !page()) {
      <app-skeleton kind="table" [rows]="8" [columns]="6" label="Loading bookings…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading bookings…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (page(); as p) {
      <p class="bk-count">{{ p.total }} {{ p.total === 1 ? 'booking' : 'bookings' }}
        @if (form.value.includeUnpaid && form.value.status !== 'PENDING_PAYMENT') { <span class="muted">including unpaid checkouts</span> }
      </p>
      @if (!p.items.length) {
        @if (filtered()) {
          <app-state-panel kind="no-results" heading="No bookings match these filters"
            message="Try a different search, or clear the filters to see every registered booking.">
            <button mat-stroked-button type="button" (click)="reset()">Clear filters</button>
          </app-state-panel>
        } @else {
          <app-state-panel kind="empty" heading="No bookings yet"
            message="Paid bookings appear here as soon as families register. Unpaid checkouts are hidden unless you switch them on." />
        }
      } @else {
        <div class="bk-table-wrap">
          <table class="bk-table">
            <thead>
              <tr>
                <th scope="col">Reference</th><th scope="col">Lead participant</th><th scope="col">People</th>
                <th scope="col">Nights</th><th scope="col">Status</th><th scope="col" class="num">Payable</th>
                <th scope="col">Registered</th>
              </tr>
            </thead>
            <tbody>
              @for (b of p.items; track b.reference) {
                <tr (click)="open(b.reference)" [class.bk-row--unpaid]="b.bookingStatus === 'PENDING_PAYMENT'">
                  <td class="bk-ref"><a [routerLink]="['/admin/bookings', b.reference]" (click)="$event.stopPropagation()">{{ b.reference }}</a>
                    <span class="muted bk-mobile">{{ b.maskedMobile }}</span></td>
                  <td class="bk-lead"><strong>{{ b.leadName }}</strong><span class="muted">{{ b.leadChurch }}, {{ b.leadPlace }}</span></td>
                  <td data-label="People">{{ b.participants }} <span class="muted">({{ b.adults }}A {{ b.children }}C)</span></td>
                  <td data-label="Nights">{{ b.accommodationNights || 'None' }}</td>
                  <td class="bk-status">
                    <span class="pill" [attr.data-state]="b.bookingStatus">{{ statusLabel(b.bookingStatus) }}</span>
                    @if (b.openReview) { <span class="chip chip--alert">Review open</span> }
                    @if (b.bookingStatus !== 'CONFIRMED' && b.paymentStatus !== 'PAID') { <span class="chip">{{ paymentLabel(b.paymentStatus) }}</span> }
                  </td>
                  <td class="num" data-label="Payable">{{ b.payable | paise }}
                    @if (b.paid && b.paid !== b.payable) { <span class="muted bk-paid">paid {{ b.paid | paise }}</span> }</td>
                  <td data-label="Registered">{{ b.createdAt | ist }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
        <mat-paginator [length]="p.total" [pageIndex]="pageIndex()" [pageSize]="pageSize()" [pageSizeOptions]="pageSizes"
                       (page)="onPage($event)" aria-label="Pages of bookings" />
      }
    }
  `,
})
export class BookingsListComponent implements OnInit {
  private inflight: Subscription | null = null;
  private readonly api = inject(AdminApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  readonly pageSizes = PAGE_SIZES;
  readonly page = signal<BookingPage | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly loadError = signal<ErrorView | null>(null);
  readonly pageIndex = signal(0);
  readonly pageSize = signal(25);
  readonly filtered = signal(false);

  readonly form = new FormGroup({
    q: new FormControl('', { nonNullable: true }),
    status: new FormControl<AdminBookingStatus | ''>('', { nonNullable: true }),
    accommodation: new FormControl<BookingFilters['accommodation']>('', { nonNullable: true }),
    night: new FormControl('', { nonNullable: true }),
    createdFrom: new FormControl('', { nonNullable: true }),
    createdTo: new FormControl('', { nonNullable: true }),
    includeUnpaid: new FormControl(false, { nonNullable: true }),
  });

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((qp) => {
      this.form.setValue({
        q: qp.get('q') ?? '',
        status: (qp.get('status') ?? '') as AdminBookingStatus | '',
        accommodation: (qp.get('accommodation') ?? '') as BookingFilters['accommodation'],
        night: qp.get('night') ?? '',
        createdFrom: qp.get('createdFrom') ?? '',
        createdTo: qp.get('createdTo') ?? '',
        includeUnpaid: qp.get('includeUnpaid') === 'true',
      }, { emitEvent: false });
      this.pageIndex.set(Math.max(0, Number(qp.get('page') ?? 0) || 0));
      const size = Number(qp.get('size') ?? 25);
      this.pageSize.set(PAGE_SIZES.includes(size) ? size : 25);
      this.load();
    });
    this.form.controls.q.valueChanges
      .pipe(debounceTime(350), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.applyFilters());
    const c = this.form.controls;
    merge(c.status.valueChanges, c.accommodation.valueChanges, c.night.valueChanges, c.createdFrom.valueChanges,
      c.createdTo.valueChanges, c.includeUnpaid.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.applyFilters());
  }

  filters(): BookingFilters {
    const v = this.form.getRawValue();
    return {
      q: v.q.trim(),
      status: v.status,
      accommodation: v.accommodation,
      night: v.night,
      createdFrom: v.createdFrom,
      createdTo: v.createdTo,
      includeUnpaid: v.status === 'PENDING_PAYMENT' ? false : v.includeUnpaid,
    };
  }

  load(): void {
    const f = this.filters();
    this.filtered.set(Object.values(f).some((v) => v !== '' && v !== false && v !== undefined));
    this.loading.set(true);
    this.error.set(null);
    this.loadError.set(null);
    this.inflight?.unsubscribe(); // a newer filter/page wins; never show a stale response
    this.inflight = this.api.getBookings(f, this.pageIndex(), this.pageSize()).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.page.set(null); // never show the previous filter's rows as if they matched
        this.loadError.set(errorView(e, 'Bookings'));
      },
    });
  }

  private navigate(page: number, size: number): void {
    const params: Params = { page: page || null, size: size === 25 ? null : size };
    for (const [k, v] of Object.entries(this.filters())) {
      params[k] = v === '' || v === false ? null : v;
    }
    void this.router.navigate([], { relativeTo: this.route, queryParams: params, replaceUrl: true });
  }

  applyFilters(): void {
    this.navigate(0, this.pageSize());
  }

  onPage(e: PageEvent): void {
    this.navigate(e.pageSize !== this.pageSize() ? 0 : e.pageIndex, e.pageSize);
  }

  reset(): void {
    void this.router.navigate([], { relativeTo: this.route, queryParams: {}, replaceUrl: true });
  }

  open(reference: string): void {
    void this.router.navigate(['/admin/bookings', reference]);
  }

  openExport(): void {
    this.dialog.open(ExportDialogComponent, { data: { filters: this.filters(), total: this.page()?.total ?? 0 }, width: '480px' });
  }

  statusLabel(s: string): string {
    return bookingStatusLabel(s);
  }

  paymentLabel(s: string): string {
    return paymentStatusLabel(s);
  }
}
