import { Component, OnInit, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatExpansionModule } from '@angular/material/expansion';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';

import { AdminApiService } from '../core/admin-api.service';
import { Building, Floor, Room } from '../core/admin.models';
import { applyServerErrors } from '../core/format';
import {
  BuildingDialogComponent,
  BuildingDialogData,
  FloorDialogComponent,
  FloorDialogData,
  RoomDialogComponent,
  RoomDialogData,
} from './accommodation-dialogs';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';

const POLICY_LABELS: Record<Room['genderPolicy'], string> = {
  MALE: "Men's dorm",
  FEMALE: "Women's dorm",
  FAMILY: 'Family room',
};

/** Building → floor → room management (docs/06 §6). Nothing is deleted; items are deactivated. */
@Component({
  selector: 'app-accommodation',
  standalone: true,
  imports: [MatExpansionModule, MatButtonModule, MatIconModule, MatDialogModule, MatProgressBarModule, MatSnackBarModule,
    SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page-header">
      <h1 class="page-title">Buildings &amp; rooms</h1>
      <button mat-flat-button color="primary" type="button" (click)="addBuilding()" data-testid="add-building">
        <mat-icon>add</mat-icon> Add building
      </button>
    </div>
    <p class="muted">Room stock applies to each night (15 and 16 Jan). Inventory totals update automatically.</p>
@if (loading() && !(buildings().length)) {
      <app-skeleton kind="cards" [rows]="2" label="Loading buildings and rooms…" />
    } @else if (loading()) {
      <mat-progress-bar mode="indeterminate" aria-label="Loading buildings and rooms…" />
    }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (error()) {
      <p class="form-error" role="alert">{{ error() }}</p>
    }
    @if (!loading() && !loadError() && buildings().length === 0) {
      <p class="empty-state">No buildings yet. Add the first building to start configuring rooms.</p>
    }
    <mat-accordion multi>
      @for (b of buildings(); track b.id) {
        <mat-expansion-panel [expanded]="buildings().length === 1">
          <mat-expansion-panel-header>
            <mat-panel-title>{{ b.name }}</mat-panel-title>
            <mat-panel-description>
              {{ roomCount(b) }} rooms · {{ placeCount(b) }} places @if (!b.active) { · <strong>inactive</strong> }
            </mat-panel-description>
          </mat-expansion-panel-header>
          <div class="action-row">
            <button mat-stroked-button type="button" (click)="editBuilding(b)">Edit building</button>
            @if (b.active) {
              <button mat-stroked-button type="button" (click)="addFloor(b)">Add floor</button>
            }
          </div>
          @for (f of b.floors ?? []; track f.id) {
            <section class="floor-block">
              <div class="floor-block__header">
                <h3>{{ f.name }} @if (!f.active) { <span class="muted">(inactive)</span> }</h3>
                <span class="spacer"></span>
                <button mat-button type="button" (click)="editFloor(b, f)">Edit floor</button>
                @if (f.active && b.active) {
                  <button mat-button color="primary" type="button" (click)="addRoom(f)">Add room</button>
                }
              </div>
              @if ((f.rooms ?? []).length === 0) {
                <p class="muted">No rooms on this floor.</p>
              } @else {
                <div class="table-scroll">
                  <table class="data-table">
                    <thead>
                      <tr><th>Room</th><th>Type</th><th>Capacity</th><th>Beds</th><th>Mats</th><th>Status</th><th></th></tr>
                    </thead>
                    <tbody>
                      @for (r of f.rooms ?? []; track r.id) {
                        <tr [class.inactive-row]="!r.active">
                          <td>{{ r.roomCode }}</td>
                          <td>{{ policyLabel(r) }}</td>
                          <td>{{ r.physicalCapacity }}</td>
                          <td>{{ r.bedStock }}</td>
                          <td>{{ r.matStock }}</td>
                          <td>{{ r.active ? 'Active' : 'Inactive' }}</td>
                          <td>
                            <button mat-icon-button type="button" [attr.aria-label]="'Edit room ' + r.roomCode" (click)="editRoom(f, r)">
                              <mat-icon>edit</mat-icon>
                            </button>
                          </td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              }
            </section>
          }
        </mat-expansion-panel>
      }
    </mat-accordion>
  `,
})
export class AccommodationComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly buildings = signal<Building[]>([]);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getBuildings().subscribe({
      next: (b) => {
        this.loading.set(false);
        this.buildings.set(b);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(e, 'Buildings and rooms'));
      },
    });
  }

  roomCount(b: Building): number {
    return (b.floors ?? []).reduce((n, f) => n + (f.rooms ?? []).length, 0);
  }

  /** Display total of active configured places (beds + mats) in the building. */
  placeCount(b: Building): number {
    return (b.floors ?? [])
      .flatMap((f) => f.rooms ?? [])
      .filter((r) => r.active)
      .reduce((n, r) => n + r.bedStock + r.matStock, 0);
  }

  policyLabel(r: Room): string {
    return POLICY_LABELS[r.genderPolicy];
  }

  addBuilding(): void {
    this.open<BuildingDialogData>(BuildingDialogComponent, {}, 'Building added.');
  }
  editBuilding(building: Building): void {
    this.open<BuildingDialogData>(BuildingDialogComponent, { building }, 'Building saved.');
  }
  addFloor(b: Building): void {
    this.open<FloorDialogData>(FloorDialogComponent, { buildingId: b.id }, 'Floor added.');
  }
  editFloor(b: Building, floor: Floor): void {
    this.open<FloorDialogData>(FloorDialogComponent, { buildingId: b.id, floor }, 'Floor saved.');
  }
  addRoom(f: Floor): void {
    this.open<RoomDialogData>(RoomDialogComponent, { floorId: f.id }, 'Room added. Inventory updated for both nights.');
  }
  editRoom(f: Floor, room: Room): void {
    this.open<RoomDialogData>(RoomDialogComponent, { floorId: f.id, room }, 'Room saved.');
  }

  private open<D>(component: unknown, data: D, done: string): void {
    this.dialog
      .open(component as never, { data, width: '520px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed()
      .subscribe((result: unknown) => {
        if (result) {
          this.snack.open(done, 'OK', { duration: 3000 });
          this.load();
        }
      });
  }
}
