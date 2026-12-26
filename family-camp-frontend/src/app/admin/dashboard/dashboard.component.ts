import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterLink } from '@angular/router';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { DashboardPoolNight, DashboardSummary } from '../core/admin.models';
import { IstPipe, PaisePipe } from '../core/format';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';

interface Attention {
  count: number;
  label: string;
  hint: string;
  level: 'critical' | 'warning' | 'info';
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];

/** "Fri 15 Jan" from an ISO camp date (a calendar date, so no time-zone shift). */
export function campDay(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number);
  return `${DAYS[new Date(Date.UTC(y, m - 1, d)).getUTCDay()]} ${d} ${MONTHS[m - 1]}`;
}

const POOL_LABEL: Record<string, string> = {
  BED_FAMILY: 'Beds, family rooms',
  MAT_MALE: "Mats, men's dorm",
  MAT_FEMALE: "Mats, women's dorm",
};

const NOTIFICATION_LABEL: Record<string, string> = {
  LATE_PAYMENT_REVIEW: 'Late payment',
  PAYMENT_AFTER_REGISTRATION_CLOSE: 'Paid after close',
  PAYMENT_AMOUNT_MISMATCH: 'Amount mismatch',
  DUPLICATE_PAYMENT: 'Duplicate payment',
  WEBHOOK_FAILURE: 'Webhook failure',
  UNMATCHED_PAYMENT: 'Unmatched payment',
  CANCELLED_BOOKING_PAYMENT: 'Paid on cancelled booking',
  STALE_PENDING_PAYMENT: 'Stale pending payment',
  INVENTORY_DISCREPANCY: 'Inventory discrepancy',
  EMAIL_FAILURE: 'Email failure',
  DUPLICATE_PARTICIPANT_SUSPECTED: 'Possible duplicate',
};

/**
 * docs/06 §3 dashboard. Every figure is a backend aggregate (docs/03 §7); this component only lays them out.
 * Registrations exclude unpaid checkouts (A8), which are shown apart and labelled as not counted.
 */
@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [RouterLink, MatButtonModule, MatIconModule, MatProgressBarModule, MatTooltipModule, PaisePipe, IstPipe,
    SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page-header">
      <h1>Dashboard</h1>
      <div class="dash-updated">
        @if (data(); as d) { <span>Updated {{ d.generatedAt | ist }}</span> }
        <button mat-icon-button type="button" [attr.aria-label]="loading() ? 'Refreshing…' : 'Refresh'" matTooltip="Refresh" (click)="load()" [disabled]="loading()">
          <mat-icon [class.dash-spin]="loading()">refresh</mat-icon>
        </button>
      </div>
    </div>
    @if (loading() && !data()) {
      <app-skeleton kind="stats" [rows]="4" label="Loading the dashboard…" />
      <app-skeleton kind="cards" [rows]="2" label="Loading the dashboard…" />
    }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="data() ? 'Showing the figures from ' + (data()!.generatedAt | ist) + '. ' + le.message : le.message"
        [retryable]="le.retryable" [retrying]="loading()" (retry)="load()" />
    }

    @if (data(); as d) {
      <section class="dash-attention" [attr.data-level]="topLevel()" aria-labelledby="attention-h">
        <h2 id="attention-h" class="dash-h">Needs attention</h2>
        @if (attention().length) {
          <ul>
            @for (a of attention(); track a.label) {
              <li [attr.data-level]="a.level">
                <mat-icon aria-hidden="true">{{ a.level === 'critical' ? 'error' : a.level === 'warning' ? 'warning' : 'info' }}</mat-icon>
                <span class="dash-attention__count">{{ a.count }}</span>
                <span><strong>{{ a.label }}</strong><small>{{ a.hint }}</small></span>
              </li>
            }
          </ul>
        } @else {
          <p><mat-icon aria-hidden="true">check_circle</mat-icon> Nothing needs attention right now.</p>
        }
      </section>

      <section class="dash-kpis" aria-label="Headline figures">
        <div class="dash-kpi">
          <span class="dash-kpi__label">Registrations</span>
          <span class="dash-kpi__value">{{ d.registrations.registrations }}</span>
          <span class="dash-kpi__note">{{ d.registrations.confirmedBookings }} confirmed, {{ d.registrations.paymentReviewBookings }} under review</span>
        </div>
        <div class="dash-kpi">
          <span class="dash-kpi__label">Participants</span>
          <span class="dash-kpi__value">{{ d.registrations.participants }}</span>
          <span class="dash-kpi__note">{{ people(d.registrations.adults, d.registrations.children) }}</span>
        </div>
        <div class="dash-kpi">
          <span class="dash-kpi__label">Net collected</span>
          <span class="dash-kpi__value">{{ d.money.netCollections | paise }}</span>
          <span class="dash-kpi__note">{{ d.payments.capturedCount }} Razorpay payments received</span>
        </div>
        <div class="dash-kpi dash-kpi--muted">
          <span class="dash-kpi__label">Unpaid checkouts</span>
          <span class="dash-kpi__value">{{ d.registrations.unpaidCheckouts }}</span>
          <span class="dash-kpi__note">Not registrations; not counted anywhere</span>
        </div>
      </section>

      <section class="dash-card" aria-labelledby="attendance-h">
        <h2 id="attendance-h" class="dash-h">Attendance by day</h2>
        <p class="dash-sub">Participants who selected each day (confirmed bookings).</p>
        <div class="dash-days">
          @for (a of d.attendance; track a.date) {
            <div class="dash-day">
              <span class="dash-day__date">{{ day(a.date) }}</span>
              <span class="dash-day__value">{{ a.confirmed }}</span>
              <span class="dash-kpi__note">{{ people(a.adults, a.children) }}</span>
              @if (a.underReview) { <span class="dash-kpi__note">+{{ a.underReview }} with payment under review</span> }
            </div>
          }
        </div>
      </section>

      <section class="dash-card" aria-labelledby="accommodation-h">
        <h2 id="accommodation-h" class="dash-h">Accommodation by night</h2>
        <p class="dash-legend">
          <span><i class="sw sw--allocated"></i>Room allocated</span>
          <span><i class="sw sw--paid"></i>Paid, awaiting room</span>
          <span><i class="sw sw--held"></i>Held at checkout</span>
          <span><i class="sw sw--free"></i>Available</span>
        </p>
        @for (n of nights(); track n.night) {
          <h3 class="dash-night">Night of {{ day(n.night) }}</h3>
          <div class="dash-table-wrap">
            <table class="dash-table">
              <thead>
                <tr><th scope="col">Pool</th><th scope="col" class="dash-bar-col"><span class="cdk-visually-hidden">Usage</span></th>
                  <th scope="col">Capacity</th><th scope="col">Allocated</th><th scope="col">Awaiting room</th>
                  <th scope="col">Held</th><th scope="col">Available</th></tr>
              </thead>
              <tbody>
                @for (p of n.pools; track p.type + p.pool) {
                  <tr [class.dash-row--warn]="!p.consistent">
                    <th scope="row">
                      {{ poolLabel(p) }}
                      @if (!p.consistent) { <mat-icon class="dash-warn" matTooltip="Counters do not match rooms, holds or bookings" aria-label="Inventory discrepancy">warning</mat-icon> }
                    </th>
                    <td class="dash-bar-col">
                      <div class="dash-bar" [matTooltip]="barTip(p)" role="img" [attr.aria-label]="barTip(p)">
                        @if (p.total > 0) {
                          <i class="sw--allocated" [style.flex-grow]="p.allocated"></i>
                          <i class="sw--paid" [style.flex-grow]="p.paidUnallocated"></i>
                          <i class="sw--held" [style.flex-grow]="p.held"></i>
                          <i class="sw--free" [style.flex-grow]="p.available"></i>
                        }
                      </div>
                    </td>
                    <td data-label="Capacity">{{ p.total }}</td>
                    <td data-label="Allocated">{{ p.allocated }}</td>
                    <td data-label="Awaiting room">{{ p.paidUnallocated }}</td>
                    <td data-label="Held">{{ p.held }}</td>
                    <td data-label="Available" class="dash-avail" [class.dash-zero]="p.total > 0 && p.available === 0"><strong>{{ p.available }}</strong></td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      </section>

      <section class="dash-card" aria-labelledby="money-h">
        <h2 id="money-h" class="dash-h">Money</h2>
        <div class="dash-money">
          <dl>
            <dt>Registration fees</dt><dd>{{ d.money.registrationFees | paise }}</dd>
            <dt>Accommodation, gross</dt><dd>{{ d.money.accommodationGross | paise }}</dd>
            <dt>MGH subsidy</dt><dd>−{{ d.money.accommodationSubsidy | paise }}</dd>
            <dt>Accommodation, after subsidy</dt><dd>{{ d.money.accommodationGross - d.money.accommodationSubsidy | paise }}</dd>
            <dt class="dash-total">Payable, confirmed bookings</dt><dd class="dash-total">{{ d.money.payable | paise }}</dd>
          </dl>
          <dl>
            <dt>Razorpay, verified</dt><dd>{{ d.money.verifiedCollections | paise }}</dd>
            <dt>Collected manually</dt><dd>{{ d.money.manualCollections | paise }}</dd>
            <dt>Refunds processed</dt><dd>−{{ d.money.refundsProcessed | paise }}</dd>
            <dt class="dash-total">Net collected</dt><dd class="dash-total">{{ d.money.netCollections | paise }}</dd>
            @if (d.money.refundsPending) { <dt>Refunds pending</dt><dd>{{ d.money.refundsPending | paise }}</dd> }
          </dl>
          <dl data-testid="support">
            <dt>Paying full accommodation</dt><dd>{{ d.money.fullPaymentBookings }} {{ d.money.fullPaymentBookings === 1 ? 'booking' : 'bookings' }}</dd>
            <dt>Subsidy waived</dt><dd>{{ d.money.subsidyWaived | paise }}</dd>
            <dt>Gift offerings with bookings (paid)</dt><dd>{{ d.money.giftOfferings | paise }}</dd>
          </dl>
          <dl data-testid="standalone-gifts">
            <dt><a routerLink="/admin/gift-offerings">Standalone gift offerings</a></dt>
            <dd>{{ d.money.standaloneGiftCount }} successful, {{ d.money.standaloneGiftNet | paise }} net</dd>
          </dl>
          <p class="dash-sub">Standalone gift offerings have no booking and are not part of net collected above.</p>
        </div>
        <p class="dash-sub">
          Payment attempts: {{ d.payments.capturedCount }} received, {{ d.payments.failedCount }} failed,
          {{ d.payments.inProgressCount }} in progress.
          @if (d.registrations.cancelledBookings) { {{ d.registrations.cancelledBookings }} cancelled bookings. }
        </p>
      </section>

      @if (d.recentNotifications.length) {
        <section class="dash-card" aria-labelledby="notes-h">
          <h2 id="notes-h" class="dash-h">Open notifications</h2>
          <ul class="dash-notes">
            @for (n of d.recentNotifications; track n.id) {
              <li [attr.data-level]="n.severity.toLowerCase()">
                <span class="dash-notes__type">{{ notificationLabel(n.type) }}</span>
                <span class="dash-notes__title">{{ n.title }}</span>
                <span class="dash-notes__meta">
                  @if (n.bookingReference) { <code>{{ n.bookingReference }}</code> }
                  {{ n.createdAt | ist }}
                </span>
              </li>
            }
          </ul>
        </section>
      }
    }
  `,
})
export class DashboardComponent implements OnInit {
  private readonly api = inject(AdminApiService);

  readonly data = signal<DashboardSummary | null>(null);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);

  readonly nights = computed(() => {
    const byNight = new Map<string, DashboardPoolNight[]>();
    for (const p of this.data()?.accommodation ?? []) {
      byNight.set(p.night, [...(byNight.get(p.night) ?? []), p]);
    }
    return [...byNight.entries()].map(([night, pools]) => ({ night, pools }));
  });

  /** Highest severity present, or "calm" when the list is empty; colours the card edge. */
  readonly topLevel = computed(() => {
    const levels = this.attention().map((a) => a.level);
    return levels.includes('critical') ? 'critical' : levels.includes('warning') ? 'warning' : levels.length ? 'info' : 'calm';
  });

  readonly attention = computed<Attention[]>(() => {
    const d = this.data();
    if (!d) {
      return [];
    }
    const e = d.exceptions;
    const items: Attention[] = [
      { count: e.openPaymentReviews, label: 'Payments to review', hint: 'Late, mismatched or duplicate payments', level: 'critical' },
      { count: e.integrityIssues, label: 'Data integrity issues', hint: 'Records that disagree with each other', level: 'critical' },
      { count: e.inventoryDiscrepancies, label: 'Inventory discrepancies', hint: 'Pool counters do not match rooms, holds or bookings', level: 'critical' },
      { count: e.webhookFailures, label: 'Webhook failures', hint: 'Razorpay events that could not be processed', level: 'warning' },
      { count: e.emailFailures, label: 'Emails failed', hint: 'Confirmation or receipt emails not delivered', level: 'warning' },
      { count: e.refundsPending, label: 'Refunds to process', hint: 'Recorded but not yet marked processed', level: 'warning' },
      { count: e.openNotifications, label: 'Open notifications', hint: e.criticalNotifications ? `${e.criticalNotifications} critical` : 'Listed below', level: e.criticalNotifications ? 'critical' : 'info' },
      { count: e.staleUnpaidCheckouts, label: 'Stale unpaid checkouts', hint: 'Started over 30 minutes ago and never paid', level: 'info' },
    ];
    return items.filter((i) => i.count > 0);
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getDashboardSummary().subscribe({
      next: (d) => {
        this.data.set(d);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loadError.set(errorView(e, 'The dashboard'));
        this.loading.set(false);
      },
    });
  }

  people(adults: number, children: number): string {
    return `${adults} ${adults === 1 ? 'adult' : 'adults'}, ${children} ${children === 1 ? 'child' : 'children'}`;
  }

  day(iso: string): string {
    return campDay(iso);
  }

  poolLabel(p: DashboardPoolNight): string {
    return POOL_LABEL[`${p.type}_${p.pool}`] ?? `${p.type} ${p.pool}`;
  }

  notificationLabel(type: string): string {
    return NOTIFICATION_LABEL[type] ?? type;
  }

  barTip(p: DashboardPoolNight): string {
    return p.total === 0
      ? 'No capacity configured'
      : `${p.allocated} allocated, ${p.paidUnallocated} awaiting room, ${p.held} held, ${p.available} available of ${p.total}`;
  }
}
