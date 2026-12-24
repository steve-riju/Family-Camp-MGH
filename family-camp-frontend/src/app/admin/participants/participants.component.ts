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
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { debounceTime, distinctUntilChanged, merge, Subscription } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { ParticipantFilters, ParticipantPage, ParticipantRow } from '../core/admin.models';
import { bookingStatusLabel, dayMonth, poolLabel } from '../core/labels';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';

const PAGE_SIZES = [25, 50, 100];

/**
 * docs/06 §5 participant search. Filters live in the URL. Rows open the participant in their booking, where
 * corrections go through the audited edit (D9). Unpaid checkouts and cancelled people only when asked (A8, B2).
 */
@Component({
  selector: 'app-participants',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatPaginatorModule, MatProgressBarModule, MatSelectModule, MatSlideToggleModule,
    SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page-header"><h1>Participants</h1></div>

    <form class="bk-filters" [formGroup]="form" (ngSubmit)="$event.preventDefault()">
      <mat-form-field appearance="outline" class="bk-search" subscriptSizing="dynamic">
        <mat-icon matPrefix>search</mat-icon>
        <mat-label>Search</mat-label>
        <input matInput formControlName="q" placeholder="Name, church, place or booking reference" autocomplete="off" />
        @if (form.value.q) {
          <button matSuffix mat-icon-button type="button" aria-label="Clear search" (click)="form.controls.q.setValue('')"><mat-icon>close</mat-icon></button>
        }
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Show</mat-label>
        <mat-select formControlName="scope">
          <mat-option value="">Registered</mat-option>
          <mat-option value="CANCELLED">Cancelled</mat-option>
          <mat-option value="UNPAID">Unpaid checkouts</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Age group</mat-label>
        <mat-select formControlName="ageClass">
          <mat-option value="">Everyone</mat-option>
          <mat-option value="ADULT">Adults (13+)</mat-option>
          <mat-option value="CHILD">Children (12 and under)</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Gender</mat-label>
        <mat-select formControlName="gender">
          <mat-option value="">Any</mat-option>
          <mat-option value="MALE">Male</mat-option>
          <mat-option value="FEMALE">Female</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Attending on</mat-label>
        <mat-select formControlName="day">
          <mat-option value="">Any day</mat-option>
          <mat-option value="2027-01-15">15 Jan</mat-option>
          <mat-option value="2027-01-16">16 Jan</mat-option>
          <mat-option value="2027-01-17">17 Jan</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Accommodation</mat-label>
        <mat-select formControlName="accommodation">
          <mat-option value="">Any or none</mat-option>
          <mat-option value="ANY">Needs accommodation</mat-option>
          <mat-option value="BED">Bed, family room</mat-option>
          <mat-option value="MAT_MALE">Mat, men's dormitory</mat-option>
          <mat-option value="MAT_FEMALE">Mat, women's dormitory</mat-option>
          <mat-option value="NONE">No accommodation</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Room</mat-label>
        <mat-select formControlName="room">
          <mat-option value="">Any</mat-option>
          <mat-option value="AWAITING">Waiting for a room</mat-option>
          <mat-option value="ALLOCATED">All nights have a room</mat-option>
          <mat-option value="REVIEW">Under payment review</mat-option>
        </mat-select>
      </mat-form-field>
      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Sort by</mat-label>
        <mat-select formControlName="sort">
          <mat-option value="">Name</mat-option>
          <mat-option value="church">Church</mat-option>
          <mat-option value="place">Place</mat-option>
          <mat-option value="age">Age</mat-option>
          <mat-option value="registered,desc">Newest booking</mat-option>
        </mat-select>
      </mat-form-field>
      <div class="bk-filters__end">
        <mat-slide-toggle formControlName="duplicates">Possible duplicates only</mat-slide-toggle>
        @if (filtered()) { <button mat-button type="button" (click)="reset()">Clear filters</button> }
      </div>
    </form>

    @if (loading() && !page()) {
      <app-skeleton kind="table" [rows]="8" [columns]="6" label="Loading participants…" />
    } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading participants…" /> }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (page(); as p) {
      <p class="bk-count">{{ p.total }} {{ p.total === 1 ? 'participant' : 'participants' }}</p>
      @if (!p.items.length) {
        @if (filtered()) {
          <app-state-panel kind="no-results" icon="person_search" heading="No participants match these filters"
            message="Try a different name, church or place, or clear the filters.">
            <button mat-stroked-button type="button" (click)="reset()">Clear filters</button>
          </app-state-panel>
        } @else {
          <app-state-panel kind="empty" icon="group" heading="No participants yet"
            message="Everyone in a paid booking appears here." />
        }
      } @else {
        <div class="bk-table-wrap">
          <table class="bk-table ps-table">
            <thead>
              <tr>
                <th scope="col">Name</th><th scope="col">Church and place</th><th scope="col">Attending</th>
                <th scope="col">Accommodation</th><th scope="col">Booking</th>
              </tr>
            </thead>
            <tbody>
              @for (r of p.items; track r.id) {
                <tr (click)="open(r)">
                  <td class="ps-name">
                    <strong>{{ r.fullName }}</strong>
                    <span class="muted">{{ r.age }} years, {{ r.ageCategory === 'CHILD' ? 'child' : 'adult' }}, {{ r.gender === 'MALE' ? 'male' : 'female' }}</span>
                    @if (r.possibleDuplicate) { <span class="chip chip--wait">Possible duplicate</span> }
                    @if (r.status === 'CANCELLED') { <span class="chip">Cancelled</span> }
                  </td>
                  <td class="ps-church">{{ r.churchName }}<span class="muted">{{ r.place }}</span></td>
                  <td data-label="Attending">{{ days(r.attendanceDates) }}</td>
                  <td data-label="Stay" class="ps-stay">
                    @if (!r.nights.length) { <span class="muted">None</span> }
                    @else {
                      <span>{{ pool(r) }}</span>
                      @for (n of r.nights; track n.night) {
                        <span class="ps-night">{{ day(n.night) }}:
                          @if (n.room) { {{ n.room }} }
                          @else if (n.status === 'CONFIRMED') { <span class="chip chip--wait">Awaiting room</span> }
                          @else { <span class="chip">{{ n.status === 'PAYMENT_REVIEW' ? 'Under review' : 'Unpaid' }}</span> }
                        </span>
                      }
                    }
                  </td>
                  <td class="ps-booking">
                    <a class="bk-ref" [routerLink]="['/admin/bookings', r.bookingReference]" [fragment]="'p-' + r.id"
                       (click)="$event.stopPropagation()">{{ r.bookingReference }}</a>
                    <span class="pill" [attr.data-state]="r.bookingStatus">{{ statusLabel(r.bookingStatus) }}</span>
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
        <mat-paginator [length]="p.total" [pageIndex]="pageIndex()" [pageSize]="pageSize()" [pageSizeOptions]="pageSizes"
                       (page)="onPage($event)" aria-label="Pages of participants" />
      }
    }
  `,
})
export class ParticipantsComponent implements OnInit {
  private inflight: Subscription | null = null;
  private readonly api = inject(AdminApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly pageSizes = PAGE_SIZES;
  readonly page = signal<ParticipantPage | null>(null);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly error = signal<string | null>(null);
  readonly pageIndex = signal(0);
  readonly pageSize = signal(25);
  readonly filtered = signal(false);

  readonly form = new FormGroup({
    q: new FormControl('', { nonNullable: true }),
    scope: new FormControl<ParticipantFilters['scope']>('', { nonNullable: true }),
    ageClass: new FormControl<ParticipantFilters['ageClass']>('', { nonNullable: true }),
    gender: new FormControl<ParticipantFilters['gender']>('', { nonNullable: true }),
    day: new FormControl('', { nonNullable: true }),
    accommodation: new FormControl<ParticipantFilters['accommodation']>('', { nonNullable: true }),
    room: new FormControl<ParticipantFilters['room']>('', { nonNullable: true }),
    sort: new FormControl('', { nonNullable: true }),
    duplicates: new FormControl(false, { nonNullable: true }),
  });

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((qp) => {
      const v = (k: string) => qp.get(k) ?? '';
      this.form.setValue({
        q: v('q'),
        scope: v('scope') as ParticipantFilters['scope'],
        ageClass: v('ageClass') as ParticipantFilters['ageClass'],
        gender: v('gender') as ParticipantFilters['gender'],
        day: v('day'),
        accommodation: v('accommodation') as ParticipantFilters['accommodation'],
        room: v('room') as ParticipantFilters['room'],
        sort: v('sort'),
        duplicates: qp.get('duplicates') === 'true',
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
    merge(c.scope.valueChanges, c.ageClass.valueChanges, c.gender.valueChanges, c.day.valueChanges,
      c.accommodation.valueChanges, c.room.valueChanges, c.sort.valueChanges, c.duplicates.valueChanges)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.applyFilters());
  }

  filters(): ParticipantFilters {
    const v = this.form.getRawValue();
    return { ...v, q: v.q.trim() };
  }

  load(): void {
    const f = this.filters();
    this.filtered.set(Object.entries(f).some(([k, v]) => k !== 'sort' && v !== '' && v !== false));
    this.loading.set(true);
    this.error.set(null);
    this.loadError.set(null);
    this.inflight?.unsubscribe(); // a newer filter/page wins; never show a stale response
    this.inflight = this.api.getParticipants(f, this.pageIndex(), this.pageSize()).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.page.set(null);
        this.loadError.set(errorView(e, 'Participants'));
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

  open(r: ParticipantRow): void {
    void this.router.navigate(['/admin/bookings', r.bookingReference], { fragment: 'p-' + r.id });
  }

  days(list: string[]): string {
    return list.length ? list.map(dayMonth).join(', ') : 'No days';
  }

  day(iso: string): string {
    return dayMonth(iso);
  }

  pool(r: ParticipantRow): string {
    return r.accommodationType && r.pool ? poolLabel(r.accommodationType, r.pool) : '';
  }

  statusLabel(s: string): string {
    return bookingStatusLabel(s);
  }
}
