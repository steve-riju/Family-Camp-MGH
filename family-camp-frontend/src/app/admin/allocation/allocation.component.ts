import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatSnackBar } from '@angular/material/snack-bar';
import { RouterLink } from '@angular/router';
import { Observable, Subject, debounceTime, Subscription } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import {
  AllocationFilters,
  AllocationNight,
  AllocationParticipant,
  AllocationQueuePage,
  RoomOccupancy,
  RoomOption,
} from '../core/admin.models';
import { applyServerErrors } from '../core/format';
import { dayMonth, poolLabel, saveBlob } from '../core/labels';
import { ReasonDialogComponent, ReasonDialogData } from '../core/reason-dialog.component';
import { RoomDialogComponent, RoomDialogData, RoomDialogResult } from './room-dialog.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { WorkStatusComponent } from '../../core/ui/work-status.component';
import { ErrorView, errorView } from '../core/error-view';
import { actionError } from '../core/error-view';

/**
 * Manual room allocation (docs/07 §7–8, D11): per participant per night, never automatic. Different rooms per night
 * are allowed; "same room both nights" and families together are one all-or-nothing request.
 */
@Component({
  selector: 'app-allocation',
  standalone: true,
  imports: [FormsModule, RouterLink, MatButtonModule, MatButtonToggleModule, MatFormFieldModule, MatIconModule,
    MatInputModule, MatPaginatorModule, MatProgressBarModule, MatSelectModule, SkeletonComponent, StatePanelComponent,
    BusyLabelComponent, WorkStatusComponent],
  template: `
    <div class="page-header">
      <h1>Room allocation</h1>
      @if (page(); as p) {
        <p class="al-counts"><strong>{{ p.counts.waiting }}</strong> {{ p.counts.waiting === 1 ? 'night' : 'nights' }} waiting for a room ·
          <strong>{{ p.counts.allocated }}</strong> allocated</p>
      }
    </div>

    <div class="al-toolbar">
    <mat-button-toggle-group [(ngModel)]="view" aria-label="View" hideSingleSelectionIndicator class="al-view" (change)="viewChanged()">
      <mat-button-toggle value="people">People</mat-button-toggle>
      <mat-button-toggle value="rooms">Rooms</mat-button-toggle>
    </mat-button-toggle-group>
      <div class="rp-actions">
        <button mat-stroked-button type="button" (click)="download('xlsx')" [disabled]="!!downloading()"><app-busy [busy]="downloading() === 'xlsx'" busyText="Exporting…"><mat-icon>download</mat-icon> Excel</app-busy></button>
        <button mat-stroked-button type="button" (click)="download('csv')" [disabled]="!!downloading()"><app-busy [busy]="downloading() === 'csv'" busyText="Exporting…"><mat-icon>download</mat-icon> CSV</app-busy></button>
      </div>
    </div>

    <app-work-status [label]="working()" />
    @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }

    @if (view === 'people') {
      <div class="bk-filters">
        <mat-form-field appearance="outline" class="bk-search" subscriptSizing="dynamic">
          <mat-icon matPrefix>search</mat-icon>
          <mat-label>Search</mat-label>
          <input matInput [(ngModel)]="filters.q" (ngModelChange)="search$.next()" placeholder="Name or booking reference" autocomplete="off" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Show</mat-label>
          <mat-select [(ngModel)]="filters.show" (selectionChange)="load(0)">
            <mat-option value="waiting">Waiting for a room</mat-option>
            <mat-option value="all">Everyone with accommodation</mat-option>
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Accommodation</mat-label>
          <mat-select [(ngModel)]="filters.pool" (selectionChange)="load(0)">
            <mat-option value="">All</mat-option>
            <mat-option value="FAMILY">Beds (family rooms)</mat-option>
            <mat-option value="MALE">Mats, men's dorm</mat-option>
            <mat-option value="FEMALE">Mats, women's dorm</mat-option>
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Night</mat-label>
          <mat-select [(ngModel)]="filters.night" (selectionChange)="load(0)">
            <mat-option value="">Either night</mat-option>
            <mat-option value="2027-01-15">15 Jan</mat-option>
            <mat-option value="2027-01-16">16 Jan</mat-option>
          </mat-select>
        </mat-form-field>
      </div>

      @if (loading() && !page()) {
        <app-skeleton kind="table" [rows]="8" [columns]="4" label="Loading the allocation list…" />
      } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading the allocation list…" /> }
      @if (loadError(); as le) {
        <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
          [retrying]="loading()" (retry)="load()" />
      }
      @if (page(); as p) {
        @if (!p.items.length) {
          @if (filters.show === 'waiting' && !filters.pool && !filters.night && !filters.q) {
            <app-state-panel kind="empty" icon="task_alt" heading="Everyone with paid accommodation has a room"
              message="New paid bookings with accommodation will appear here." />
          } @else {
            <app-state-panel kind="no-results" heading="No one matches"
              message="Change the search or filters to see other participants." />
          }
        } @else {
          <ul class="al-list">
            @for (pp of p.items; track pp.participantId) {
              <li class="al-person">
                <div class="al-person__head">
                  <span class="avatar" aria-hidden="true">{{ pp.fullName.charAt(0).toUpperCase() }}</span>
                  <div>
                    <strong>{{ pp.fullName }}</strong>
                    <span class="muted">{{ pp.age }} years, {{ pp.gender === 'MALE' ? 'male' : 'female' }}{{ pp.ageCategory === 'CHILD' ? ', child' : '' }} ·
                      <a [routerLink]="['/admin/bookings', pp.bookingReference]">{{ pp.bookingReference }}</a></span>
                    <span class="muted">{{ pp.churchName }}, {{ pp.place }}</span>
                  </div>
                  <span class="chip">{{ pool(pp) }}</span>
                </div>
                @if (pp.preference) { <p class="bd-reason">Preference: {{ pp.preference }}</p> }
                @if (partial(pp)) { <p class="al-warn"><mat-icon aria-hidden="true">warning</mat-icon> Only one of two nights has a room.</p> }
                <ul class="al-nights">
                  @for (n of pp.nights; track n.accommodationNightId) {
                    <li>
                      <span class="al-night">Night of {{ day(n.night) }}</span>
                      @if (n.roomId) {
                        <span class="chip chip--ok">{{ n.roomLabel }}</span>
                        <span class="al-actions">
                          <button mat-button type="button" (click)="move(pp, n)">Change room</button>
                          <button mat-button type="button" (click)="remove(pp, n)">Remove</button>
                        </span>
                      } @else {
                        <span class="chip chip--wait">Waiting</span>
                        <span class="al-actions">
                          <button mat-stroked-button type="button" (click)="assign(pp, n)">Assign room</button>
                        </span>
                      }
                    </li>
                  }
                </ul>
              </li>
            }
          </ul>
          <mat-paginator [length]="p.total" [pageIndex]="p.page" [pageSize]="p.size" [pageSizeOptions]="[25, 50, 100]"
            (page)="onPage($event)" aria-label="Pages" />
        }
      }
    } @else {
      <div class="rv-filters">
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Rooms for</mat-label>
          <mat-select [(ngModel)]="roomPool" (selectionChange)="loadRooms()">
            <mat-option value="FAMILY">Beds (family rooms)</mat-option>
            <mat-option value="MALE">Mats, men's dorm</mat-option>
            <mat-option value="FEMALE">Mats, women's dorm</mat-option>
          </mat-select>
        </mat-form-field>
      </div>
      @if (loading() && !rooms().length) {
        <app-skeleton kind="cards" [rows]="3" label="Loading rooms…" />
      } @else if (loading()) { <mat-progress-bar mode="indeterminate" aria-label="Loading rooms…" /> }
      @if (roomsError(); as le) {
        <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
          [retrying]="loading()" (retry)="loadRooms()" />
      }
      @if (!loading() && !roomsError() && !rooms().length) {
        <app-state-panel kind="empty" icon="meeting_room" heading="No active rooms of this kind"
          message="Add rooms under Accommodation setup, or choose another kind of room." />
      }
      <ul class="al-list">
        @for (r of rooms(); track r.roomId) {
          <li class="al-person">
            <div class="al-person__head al-person__head--room">
              <div><strong>{{ r.label }}</strong><span class="muted">{{ r.stock }} {{ r.stock === 1 ? 'place' : 'places' }} per night</span></div>
              <span class="al-room__nights">
                @for (n of r.nights; track n.night) {
                  <span class="chip" [class.chip--alert]="n.remaining === 0">{{ day(n.night) }}: {{ n.allocated }}/{{ r.stock }}</span>
                }
              </span>
              <button mat-button type="button" (click)="toggleRoom(r.roomId)" [attr.aria-expanded]="openRoom()?.room?.roomId === r.roomId">
                {{ openRoom()?.room?.roomId === r.roomId ? 'Hide' : "Who's here" }}
              </button>
            </div>
            @if (openRoom(); as o) {
              @if (o.room.roomId === r.roomId) {
                <div class="bd-grid al-occupants">
                  @for (n of o.nights; track n.night) {
                    <div>
                      <h3 class="dash-h">Night of {{ day(n.night) }}</h3>
                      @if (!n.occupants.length) { <p class="muted">Empty</p> }
                      <ul class="bd-list">
                        @for (x of n.occupants; track x.allocationId) {
                          <li><span>{{ x.fullName }}</span><span class="muted">{{ x.age }}, {{ x.gender === 'MALE' ? 'M' : 'F' }} ·
                            <a [routerLink]="['/admin/bookings', x.bookingReference]">{{ x.bookingReference }}</a></span></li>
                        }
                      </ul>
                    </div>
                  }
                </div>
              }
            }
          </li>
        }
      </ul>
    }
  `,
})
export class AllocationComponent implements OnInit {
  private inflight: Subscription | null = null;
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly page = signal<AllocationQueuePage | null>(null);
  readonly rooms = signal<RoomOption[]>([]);
  readonly openRoom = signal<RoomOccupancy | null>(null);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly search$ = new Subject<void>();

  view: 'people' | 'rooms' = 'people';
  roomPool = 'FAMILY';
  /** Format being exported (null when idle). */
  readonly downloading = signal<'xlsx' | 'csv' | null>(null);
  readonly loadError = signal<ErrorView | null>(null);
  readonly roomsError = signal<ErrorView | null>(null);
  /** Label of the room change being saved (null when idle). */
  readonly working = signal<string | null>(null);
  filters: AllocationFilters = { show: 'waiting', pool: '', night: '', q: '' };
  private size = 25;

  constructor() {
    this.search$.pipe(debounceTime(300), takeUntilDestroyed(inject(DestroyRef))).subscribe(() => this.load(0));
  }

  ngOnInit(): void {
    this.load(0);
  }

  load(page = this.page()?.page ?? 0): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.inflight?.unsubscribe(); // a newer filter/page wins; never show a stale response
    this.inflight = this.api.getAllocationQueue(this.filters, page, this.size).subscribe({
      next: (p) => {
        this.page.set(p);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.page.set(null);
        this.loadError.set(errorView(e, 'The allocation list'));
      },
    });
  }

  viewChanged(): void {
    if (this.view === 'rooms') {
      this.loadRooms();
    } else {
      this.load();
    }
  }

  loadRooms(): void {
    this.loading.set(true);
    this.roomsError.set(null);
    this.openRoom.set(null);
    this.api.getAllocationRooms(this.roomPool).subscribe({
      next: (r) => {
        this.rooms.set(r);
        this.loading.set(false);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.rooms.set([]);
        this.roomsError.set(errorView(e, 'Rooms'));
      },
    });
  }

  toggleRoom(roomId: number): void {
    if (this.openRoom()?.room.roomId === roomId) {
      this.openRoom.set(null);
      return;
    }
    this.api.getRoomOccupancy(roomId).subscribe({ next: (o) => this.openRoom.set(o), error: (e) => this.fail(e) });
  }

  onPage(e: PageEvent): void {
    this.size = e.pageSize;
    this.load(e.pageIndex);
  }

  /** Offers this person's other waiting nights and waiting family members in the same pool, pre-ticking this person. */
  assign(pp: AllocationParticipant, night: AllocationNight): void {
    const family = (this.page()?.items ?? []).filter((x) => x.bookingReference === pp.bookingReference && x.pool === pp.pool);
    const candidates = family.flatMap((x) => x.nights.filter((n) => !n.roomId).map((n) => ({
      accommodationNightId: n.accommodationNightId,
      name: x.fullName,
      night: n.night,
      checked: x.participantId === pp.participantId && (n.accommodationNightId === night.accommodationNightId || !this.filters.night),
    })));
    const data: RoomDialogData = { mode: 'assign', type: pp.accommodationType, pool: pp.pool, candidates, title: `Assign a room: ${pp.fullName}` };
    this.openDialog(data, (r) => this.api.allocateRoom({ accommodationNightIds: r.accommodationNightIds, roomId: r.roomId, note: r.text || null }),
      'Room assigned.');
  }

  move(pp: AllocationParticipant, n: AllocationNight): void {
    const data: RoomDialogData = {
      mode: 'move', type: pp.accommodationType, pool: pp.pool, currentRoomId: n.roomId ?? undefined,
      candidates: [{ accommodationNightId: n.accommodationNightId, name: pp.fullName, night: n.night, checked: true }],
      title: `Change room: ${pp.fullName}, night of ${dayMonth(n.night)}`,
    };
    this.openDialog(data, (r) => this.api.reassignRoom(n.allocationId!, { roomId: r.roomId, version: n.allocationVersion!, reason: r.text }),
      'Room changed.');
  }

  remove(pp: AllocationParticipant, n: AllocationNight): void {
    this.dialog
      .open<ReasonDialogComponent, ReasonDialogData, string>(ReasonDialogComponent, {
        data: {
          title: 'Remove room assignment',
          message: `${pp.fullName} will be back in the waiting list for the night of ${dayMonth(n.night)}. Their paid place is kept.`,
          confirmLabel: 'Remove',
          requireReason: true,
        },
        width: '480px',
        maxWidth: '95vw',
      })
      .afterClosed()
      .subscribe((reason) => {
        if (reason !== undefined) {
          this.save('Removing the room assignment…', this.api.releaseRoom(n.allocationId!, { version: n.allocationVersion!, reason }),
            'Room assignment removed.');
        }
      });
  }

  /** Room list and waiting list for the current pool/night/search; audited on the server (REPORT_EXPORTED). */
  download(format: 'xlsx' | 'csv'): void {
    const pool = this.view === 'rooms' ? this.roomPool : this.filters.pool;
    const accommodation = ({ FAMILY: 'BED', MALE: 'MAT_MALE', FEMALE: 'MAT_FEMALE' } as Record<string, string>)[pool] ?? '';
    const filters = this.view === 'rooms' ? { accommodation } : { accommodation, night: this.filters.night, q: this.filters.q };
    if (this.downloading()) {
      return;
    }
    this.downloading.set(format);
    this.api.exportReport('allocations', filters, format).subscribe({
      next: (res) => {
        this.downloading.set(null);
        saveBlob(res.body as Blob, res.headers.get('Content-Disposition'), `family-camp-allocations.${format}`);
      },
      error: (e: unknown) => {
        this.downloading.set(null);
        this.error.set(`The file could not be downloaded. ${errorView(e, 'The file').message}`);
      },
    });
  }

  partial(pp: AllocationParticipant): boolean {
    const withRoom = pp.nights.filter((n) => n.roomId).length;
    return pp.nights.length > 1 && withRoom > 0 && withRoom < pp.nights.length;
  }

  pool(pp: AllocationParticipant): string {
    return poolLabel(pp.accommodationType, pp.pool);
  }

  day(iso: string): string {
    return dayMonth(iso);
  }

  private openDialog(data: RoomDialogData, action: (r: RoomDialogResult) => Observable<unknown>, done: string): void {
    this.dialog
      .open<RoomDialogComponent, RoomDialogData, RoomDialogResult>(RoomDialogComponent, { data, width: '620px', maxWidth: '95vw' })
      .afterClosed()
      .subscribe((r) => {
        if (r) {
          this.save(data.mode === 'move' ? 'Changing the room…' : 'Assigning the room…', action(r), done);
        }
      });
  }

  private fail(e: unknown): void {
    this.error.set(applyServerErrors(null, e));
    this.load();
  }

  /** One room change at a time, visible while it runs; the list reloads after the server confirmed or refused it. */
  private save(label: string, request: Observable<unknown>, done: string): void {
    if (this.working()) {
      return;
    }
    this.working.set(label);
    this.error.set(null);
    request.subscribe({
      next: () => {
        this.working.set(null);
        this.snack.open(done, 'OK', { duration: 3000 });
        this.load();
      },
      error: (e: unknown) => {
        this.working.set(null);
        const message = actionError(e);
        this.error.set(message);
        this.snack.open(message, 'OK', { duration: 8000 });
        this.load();
      },
    });
  }
}
