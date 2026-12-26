import { Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Subject, Subscription, debounceTime } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import {
  Report,
  ReportCatalog,
  ReportCell,
  ReportColumn,
  ReportFilters,
  ReportInfo,
  ReportSection,
} from '../core/admin.models';
import { applyServerErrors, formatIst, formatPaise } from '../core/format';
import { dayMonth, saveBlob } from '../core/labels';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { ErrorView, errorView } from '../core/error-view';
import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
/** Rows shown per section before "Show all"; the full set is always in the export. */
export const PREVIEW_ROWS = 100;

/**
 * docs/12 reports. The backend computes every figure; this screen only formats it. Exports contain exactly the
 * rows shown here (plus any beyond the preview), and each export is audited on the server.
 */
@Component({
  selector: 'app-reports',
  standalone: true,
  imports: [FormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressBarModule, MatSelectModule, SkeletonComponent, StatePanelComponent, BusyLabelComponent, SlowNoticeComponent],
  template: `
    @if (!code()) {
      <div class="page-header"><h1>Reports</h1></div>
      <p class="muted rp-lead">Figures come straight from the bookings. Unpaid checkouts are never counted.
        Every download is recorded in the audit log.</p>
      @if (!catalog()) {
        @if (catalogError(); as le) {
          <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
            [retrying]="catalogLoading()" (retry)="loadCatalog()" />
        } @else {
          <app-skeleton kind="cards" [rows]="3" label="Loading reports…" />
        }
      }
      @for (g of groups(); track g.name) {
        <section class="rp-group">
          <h2 class="dash-h">{{ g.name }}</h2>
          <ul class="rp-index">
            @for (r of g.reports; track r.code) {
              <li><a class="rp-item" [routerLink]="['/admin/reports', r.code]">
                <span><strong>{{ r.title }}</strong><small>{{ r.description }}</small></span>
                <mat-icon aria-hidden="true">chevron_right</mat-icon>
              </a></li>
            }
          </ul>
        </section>
      }
    } @else {
      <a class="rp-back" routerLink="/admin/reports"><mat-icon aria-hidden="true">arrow_back</mat-icon> All reports</a>
      <div class="page-header">
        <h1>{{ info()?.title ?? 'Report' }}</h1>
        <div class="rp-actions">
          <button mat-stroked-button type="button" (click)="download('xlsx')" [disabled]="!report() || busy()">
            <app-busy [busy]="exporting() === 'xlsx'" busyText="Exporting…"><mat-icon>download</mat-icon> Excel</app-busy></button>
          <button mat-stroked-button type="button" (click)="download('csv')" [disabled]="!report() || busy()">
            <app-busy [busy]="exporting() === 'csv'" busyText="Exporting…"><mat-icon>download</mat-icon> CSV</app-busy></button>
        </div>
      </div>
      @if (info(); as i) { <p class="muted rp-lead">{{ i.description }}</p> }

      @if (info(); as i) {
        <div class="rp-filters">
          @if (has('status')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Bookings</mat-label>
              <mat-select [(ngModel)]="filters.status" (selectionChange)="load()">
                <mat-option value="REGISTERED">Registered (all paid)</mat-option>
                <mat-option value="CONFIRMED">Confirmed</mat-option>
                <mat-option value="PAYMENT_REVIEW">Payment under review</mat-option>
                <mat-option value="CANCELLED">Cancelled</mat-option>
              </mat-select>
            </mat-form-field>
          }
          @if (has('day')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Camp day</mat-label>
              <mat-select [(ngModel)]="filters.day" (selectionChange)="load()">
                <mat-option value="">Every day</mat-option>
                @for (d of catalog()?.days ?? []; track d) { <mat-option [value]="d">{{ dayLabel(d) }}</mat-option> }
              </mat-select>
            </mat-form-field>
          }
          @if (has('night')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Night</mat-label>
              <mat-select [(ngModel)]="filters.night" (selectionChange)="load()">
                <mat-option value="">Both nights</mat-option>
                @for (n of catalog()?.nights ?? []; track n) { <mat-option [value]="n">Night of {{ dayMonth(n) }}</mat-option> }
              </mat-select>
            </mat-form-field>
          }
          @if (has('ageClass')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Age group</mat-label>
              <mat-select [(ngModel)]="filters.ageClass" (selectionChange)="load()">
                <mat-option value="">Everyone</mat-option>
                <mat-option value="ADULT">Adults (13+)</mat-option>
                <mat-option value="CHILD">Children (12 and under)</mat-option>
              </mat-select>
            </mat-form-field>
          }
          @if (has('accommodation')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Accommodation</mat-label>
              <mat-select [(ngModel)]="filters.accommodation" (selectionChange)="load()">
                <mat-option value="">Any</mat-option>
                <mat-option value="BED">Bed, family room</mat-option>
                <mat-option value="MAT_MALE">Mat, men's dormitory</mat-option>
                <mat-option value="MAT_FEMALE">Mat, women's dormitory</mat-option>
                <mat-option value="NONE">No accommodation</mat-option>
              </mat-select>
            </mat-form-field>
          }
          @if (has('from')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>From</mat-label>
              <input matInput type="date" [(ngModel)]="filters.from" (change)="load()" />
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>To</mat-label>
              <input matInput type="date" [(ngModel)]="filters.to" (change)="load()" />
            </mat-form-field>
          }
          @if (has('q')) {
            <mat-form-field appearance="outline" subscriptSizing="dynamic" class="rp-search">
              <mat-icon matPrefix>search</mat-icon>
              <mat-label>Search</mat-label>
              <input matInput [(ngModel)]="filters.q" (ngModelChange)="search$.next()" maxlength="100" />
            </mat-form-field>
          }
        </div>
      }

      @if (busy() && !report() && !exporting()) {
        <app-skeleton kind="table" [rows]="6" [columns]="4" label="Running the report…" />
      } @else if (busy()) {
        <mat-progress-bar mode="indeterminate" [attr.aria-label]="exporting() ? 'Exporting…' : 'Updating the report…'" />
      }
      <app-slow-notice [active]="busy()">{{ exporting() ? 'Still preparing the file. Large reports can take up to a minute.' : 'This report is taking longer than usual. Please wait.' }}</app-slow-notice>
      @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

      @if (report(); as r) {
        <p class="rp-meta">Generated {{ ist(r.generatedAt) }}</p>
        @if (r.stats.length) {
          <div class="dash-kpis rp-kpis">
            @for (s of r.stats; track s.label) {
              <div class="dash-kpi"><span class="dash-kpi__label">{{ s.label }}</span>
                <span class="dash-kpi__value">{{ s.type === 'money' ? paise(s.value) : count(s.value) }}</span></div>
            }
          </div>
        }
        @if (r.notes.length) {
          <ul class="rp-notes">@for (n of r.notes; track $index) { <li>{{ n }}</li> }</ul>
        }
        @for (s of r.sections; track $index; let si = $index) {
          <section class="dash-card">
            <h2 class="dash-h">{{ s.title }} <span class="rp-count">{{ count(s.rows.length) }} {{ s.rows.length === 1 ? 'row' : 'rows' }}</span></h2>
            @if (s.note) { <p class="dash-sub">{{ s.note }}</p> }
            @if (!s.rows.length) {
              <p class="muted">Nothing to show for these filters.</p>
            } @else {
              <div class="dash-table-wrap">
                <table class="dash-table rp-table">
                  <thead><tr>@for (c of s.columns; track c.key) { <th scope="col" [class.rp-text]="isText(c)">{{ c.label }}</th> }</tr></thead>
                  <tbody>
                    @for (row of visibleRows(s, si); track $index) {
                      <tr>@for (c of s.columns; track c.key; let ci = $index) { <td [class.rp-text]="isText(c)">{{ cell(c, row[ci]) }}</td> }</tr>
                    }
                  </tbody>
                  @if (s.totals) {
                    <tfoot><tr>@for (c of s.columns; track c.key; let ci = $index) { <td [class.rp-text]="isText(c)">{{ cell(c, s.totals[ci]) }}</td> }</tr></tfoot>
                  }
                </table>
              </div>
              @if (s.rows.length > preview && !expanded().has(si)) {
                <button mat-button type="button" class="rp-more" (click)="expand(si)">Show all {{ count(s.rows.length) }} rows</button>
              }
            }
          </section>
        }
      }
    }
  `,
})
export class ReportsComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  /** Route parameter; absent on the index. */
  readonly code = input<string>();

  readonly catalog = signal<ReportCatalog | null>(null);
  readonly report = signal<Report | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly expanded = signal(new Set<number>());
  readonly preview = PREVIEW_ROWS;
  readonly search$ = new Subject<void>();
  readonly dayMonth = dayMonth;
  filters: ReportFilters = defaultFilters();
  private running?: Subscription;

  readonly info = computed<ReportInfo | undefined>(() => this.catalog()?.reports.find((r) => r.code === this.code()));
  readonly groups = computed(() => {
    const out: { name: string; reports: ReportInfo[] }[] = [];
    for (const r of this.catalog()?.reports ?? []) {
      let g = out.find((x) => x.name === r.group);
      if (!g) {
        g = { name: r.group, reports: [] };
        out.push(g);
      }
      g.reports.push(r);
    }
    return out;
  });

  constructor() {
    // A new report (route change) starts with fresh filters.
    effect(() => {
      const code = this.code();
      untracked(() => {
        this.filters = defaultFilters();
        this.report.set(null);
        this.error.set('');
        if (code) {
          this.load();
        }
      });
    });
  }

  readonly catalogError = signal<ErrorView | null>(null);
  readonly catalogLoading = signal(false);
  /** Format being exported (null when idle). */
  readonly exporting = signal<'xlsx' | 'csv' | null>(null);

  ngOnInit(): void {
    this.loadCatalog();
    this.search$.pipe(debounceTime(350), takeUntilDestroyed(this.destroyRef)).subscribe(() => this.load());
  }

  loadCatalog(): void {
    this.catalogLoading.set(true);
    this.catalogError.set(null);
    this.api.getReportCatalog().subscribe({
      next: (c) => {
        this.catalogLoading.set(false);
        this.catalog.set(c);
        if (this.code() && !this.info()) {
          void this.router.navigate(['/admin/reports']);
        }
      },
      error: (e: unknown) => {
        this.catalogLoading.set(false);
        this.catalogError.set(errorView(e, 'Reports'));
      },
    });
  }

  has(filter: string): boolean {
    return this.info()?.filters.includes(filter) ?? false;
  }

  load(): void {
    const code = this.code();
    if (!code) {
      return;
    }
    this.running?.unsubscribe();
    this.busy.set(true);
    this.error.set('');
    this.running = this.api.runReport(code, this.filters).subscribe({
      next: (r) => {
        this.report.set(r);
        this.expanded.set(new Set());
        this.busy.set(false);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.error.set(applyServerErrors(null, e));
      },
    });
  }

  download(format: 'xlsx' | 'csv'): void {
    const code = this.code();
    if (!code) {
      return;
    }
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.exporting.set(format);
    this.error.set('');
    this.api.exportReport(code, this.filters, format).subscribe({
      next: (res) => {
        this.busy.set(false);
        this.exporting.set(null);
        saveBlob(res.body as Blob, res.headers.get('Content-Disposition'), `family-camp-${code}.${format}`);
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.exporting.set(null);
        this.error.set(e instanceof ApiError && isConnectionError(e)
          ? `The file could not be downloaded. ${errorView(e, 'Report').message}`
          : 'The download could not be created. Check the filters and try again.');
      },
    });
  }

  visibleRows(s: ReportSection, index: number): ReportCell[][] {
    return this.expanded().has(index) ? s.rows : s.rows.slice(0, PREVIEW_ROWS);
  }

  expand(index: number): void {
    this.expanded.update((set) => new Set(set).add(index));
  }

  isText(c: ReportColumn): boolean {
    return c.type === 'text' || c.type === 'date' || c.type === 'datetime';
  }

  cell(c: ReportColumn, v: ReportCell): string {
    if (v === null || v === undefined) {
      return '';
    }
    switch (c.type) {
      case 'money':
        return typeof v === 'number' ? formatPaise(v) : String(v);
      case 'int':
        return typeof v === 'number' ? this.count(v) : String(v);
      case 'date':
        return this.dayLabel(String(v));
      case 'datetime':
        return formatIst(String(v));
      default:
        return String(v);
    }
  }

  count(n: number): string {
    return n.toLocaleString('en-IN');
  }

  paise(n: number): string {
    return formatPaise(n);
  }

  ist(iso: string): string {
    return formatIst(iso);
  }

  /** "2027-01-15" → "15 Jan 2027" without the browser zone. Anything else (e.g. the "Total" label) is shown as is. */
  dayLabel(iso: string): string {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) {
      return iso;
    }
    const [y, m, d] = iso.split('-').map(Number);
    return `${d} ${MONTHS[m - 1]} ${y}`;
  }
}

/** Empty strings select the "any" options; the API ignores blank filters. */
function defaultFilters(): ReportFilters {
  return { status: 'REGISTERED', day: '', night: '', ageClass: '', accommodation: '', from: '', to: '', q: '' };
}
