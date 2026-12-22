import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatRadioModule } from '@angular/material/radio';

import { AdminApiService } from '../core/admin-api.service';
import { RoomOption } from '../core/admin.models';
import { dayMonth, poolLabel } from '../core/labels';

export interface RoomDialogCandidate {
  accommodationNightId: number;
  name: string;
  night: string;
  checked: boolean;
}

export interface RoomDialogData {
  mode: 'assign' | 'move';
  type: 'BED' | 'MAT';
  pool: 'MALE' | 'FEMALE' | 'FAMILY';
  /** assign: nights that may go into the room together (same booking, same pool, no room yet). */
  candidates: RoomDialogCandidate[];
  /** move: the room the participant is in now. */
  currentRoomId?: number;
  title: string;
}

export interface RoomDialogResult {
  roomId: number;
  accommodationNightIds: number[];
  text: string;
}

/**
 * Pick a room for one or more participant-nights. Only rooms of the booked pool are offered (A5). Remaining places
 * are shown per night; the server re-checks everything under the room lock.
 */
@Component({
  selector: 'app-room-dialog',
  standalone: true,
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatInputModule,
    MatProgressBarModule, MatRadioModule],
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <mat-dialog-content>
      <p class="dialog-message">{{ poolText }} rooms only. Each person takes one place per night.</p>
      @if (data.mode === 'assign') {
        <fieldset class="al-fieldset">
          <legend>Who and which nights</legend>
          @for (c of candidates(); track c.accommodationNightId) {
            <mat-checkbox [checked]="c.checked" (change)="toggle(c.accommodationNightId, $event.checked)">
              {{ c.name }}, night of {{ day(c.night) }}
            </mat-checkbox>
          }
        </fieldset>
      }

      @if (loading()) { <mat-progress-bar mode="indeterminate" /> }
      @if (!loading() && !rooms().length) {
        <p class="notice">No active {{ poolText }} rooms. Add rooms under Buildings &amp; rooms first.</p>
      }
      <mat-radio-group [(ngModel)]="roomId" class="al-rooms" aria-label="Room">
        @for (r of rooms(); track r.roomId) {
          <mat-radio-button [value]="r.roomId" [disabled]="!fits(r)">
            <span class="al-room">
              <strong>{{ r.label }}</strong>
              <span class="al-room__nights">
                @for (n of r.nights; track n.night) {
                  <span class="chip" [class.chip--alert]="n.remaining === 0" [class.chip--ok]="n.remaining > 0">
                    {{ day(n.night) }}: {{ n.remaining }} of {{ r.stock }} free</span>
                }
              </span>
              @if (r.roomId === data.currentRoomId) { <span class="muted">Current room</span> }
              @else if (!fits(r)) { <span class="rv-short">Not enough free places for the selected nights</span> }
              @if (r.notes) { <span class="muted">{{ r.notes }}</span> }
            </span>
          </mat-radio-button>
        }
      </mat-radio-group>

      <mat-form-field appearance="outline" class="full-width">
        <mat-label>{{ data.mode === 'move' ? 'Reason for the change (audited)' : 'Note (optional, audited)' }}</mat-label>
        <input matInput [(ngModel)]="text" maxlength="500" />
      </mat-form-field>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" mat-dialog-close>Cancel</button>
      <button mat-flat-button color="primary" type="button" (click)="submit()" [disabled]="!canSubmit()">
        {{ data.mode === 'move' ? 'Move to this room' : 'Assign room' }}
      </button>
    </mat-dialog-actions>
  `,
})
export class RoomDialogComponent implements OnInit {
  readonly data = inject<RoomDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject(MatDialogRef<RoomDialogComponent, RoomDialogResult>);
  private readonly api = inject(AdminApiService);

  readonly rooms = signal<RoomOption[]>([]);
  readonly loading = signal(true);
  readonly candidates = signal<RoomDialogCandidate[]>(this.data.candidates.map((c) => ({ ...c })));
  readonly poolText = poolLabel(this.data.type, this.data.pool);
  roomId: number | null = null;
  text = '';

  /** Places needed per night for the current selection. */
  private readonly needed = computed(() => {
    const m = new Map<string, number>();
    for (const c of this.candidates().filter((x) => x.checked)) {
      m.set(c.night, (m.get(c.night) ?? 0) + 1);
    }
    return m;
  });

  ngOnInit(): void {
    this.api.getAllocationRooms(this.data.pool).subscribe({
      next: (r) => {
        this.rooms.set(r);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  toggle(id: number, checked: boolean): void {
    this.candidates.update((list) => list.map((c) => (c.accommodationNightId === id ? { ...c, checked } : c)));
  }

  fits(r: RoomOption): boolean {
    if (r.roomId === this.data.currentRoomId) {
      return false;
    }
    if (this.data.mode === 'move') {
      const night = this.data.candidates[0]?.night;
      return (r.nights.find((n) => n.night === night)?.remaining ?? 0) > 0;
    }
    for (const [night, count] of this.needed()) {
      if ((r.nights.find((n) => n.night === night)?.remaining ?? 0) < count) {
        return false;
      }
    }
    return true;
  }

  canSubmit(): boolean {
    const room = this.rooms().find((r) => r.roomId === this.roomId);
    if (!room || !this.fits(room)) {
      return false;
    }
    if (this.data.mode === 'move') {
      return this.text.trim().length > 0;
    }
    return this.needed().size > 0;
  }

  submit(): void {
    if (!this.canSubmit() || this.roomId === null) {
      return;
    }
    const ids = this.data.mode === 'move'
      ? this.data.candidates.map((c) => c.accommodationNightId)
      : this.candidates().filter((c) => c.checked).map((c) => c.accommodationNightId);
    this.ref.close({ roomId: this.roomId, accommodationNightIds: ids, text: this.text.trim() });
  }

  day(iso: string): string {
    return dayMonth(iso);
  }
}
