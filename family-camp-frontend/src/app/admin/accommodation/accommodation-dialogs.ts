import { Component, OnInit, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { Observable } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { Building, Floor, GenderPolicy, Room } from '../core/admin.models';
import { applyServerErrors, serverError } from '../core/format';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

const SHARED = [ReactiveFormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSlideToggleModule,
  BusyLabelComponent];

/** Runs the save call, keeps the dialog open on error (with field errors), closes with the result. */
abstract class SavingDialog<T> {
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  protected abstract readonly ref: MatDialogRef<unknown, T>;

  protected persist(call: Observable<T>, form: Parameters<typeof applyServerErrors>[0]): void {
    this.saving.set(true);
    this.error.set(null);
    call.subscribe({
      next: (result) => {
        this.saving.set(false);
        this.ref.close(result);
      },
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(applyServerErrors(form, e));
      },
    });
  }
}

// --------------------------------------------------------------------------- building

export interface BuildingDialogData {
  building?: Building;
}

@Component({
  selector: 'app-building-dialog',
  standalone: true,
  imports: SHARED,
  template: `
    <h2 mat-dialog-title>{{ data.building ? 'Edit building' : 'Add building' }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()">
      <mat-dialog-content class="dialog-form">
        <mat-form-field appearance="outline">
          <mat-label>Name</mat-label>
          <input matInput formControlName="name" maxlength="100" cdkFocusInitial />
          @if (err('name')) { <mat-error>{{ err('name') }}</mat-error> }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Notes</mat-label>
          <textarea matInput formControlName="notes" maxlength="500" rows="2"></textarea>
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Sort order</mat-label>
          <input matInput type="number" formControlName="sortOrder" min="0" />
        </mat-form-field>
        @if (data.building) {
          <mat-slide-toggle formControlName="active">Active</mat-slide-toggle>
          <p class="muted">A building can be deactivated only when all its rooms are inactive.</p>
        }
        @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || saving()"><app-busy [busy]="saving()" busyText="Saving…">Save</app-busy></button>
      </mat-dialog-actions>
    </form>
  `,
})
export class BuildingDialogComponent extends SavingDialog<Building> {
  readonly data = inject<BuildingDialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject(MatDialogRef<BuildingDialogComponent, Building>);
  private readonly api = inject(AdminApiService);
  readonly form = inject(FormBuilder).nonNullable.group({
    name: [this.data.building?.name ?? '', [Validators.required, Validators.maxLength(100)]],
    notes: [this.data.building?.notes ?? '', Validators.maxLength(500)],
    sortOrder: [this.data.building?.sortOrder ?? 0, [Validators.required, Validators.min(0)]],
    active: [this.data.building?.active ?? true],
  });

  save(): void {
    const v = this.form.getRawValue();
    const b = this.data.building;
    const body = { name: v.name.trim(), notes: v.notes.trim() || null, sortOrder: v.sortOrder };
    this.persist(
      b ? this.api.updateBuilding(b.id, { ...body, active: v.active, version: b.version }) : this.api.createBuilding(body),
      this.form,
    );
  }

  err(field: string): string | null {
    return serverError(this.form.get(field));
  }
}

// --------------------------------------------------------------------------- floor

export interface FloorDialogData {
  buildingId: number;
  floor?: Floor;
}

@Component({
  selector: 'app-floor-dialog',
  standalone: true,
  imports: SHARED,
  template: `
    <h2 mat-dialog-title>{{ data.floor ? 'Edit floor' : 'Add floor' }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()">
      <mat-dialog-content class="dialog-form">
        <mat-form-field appearance="outline">
          <mat-label>Name</mat-label>
          <input matInput formControlName="name" maxlength="50" cdkFocusInitial />
          @if (err('name')) { <mat-error>{{ err('name') }}</mat-error> }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Sort order</mat-label>
          <input matInput type="number" formControlName="sortOrder" min="0" />
        </mat-form-field>
        @if (data.floor) {
          <mat-slide-toggle formControlName="active">Active</mat-slide-toggle>
          <p class="muted">A floor can be deactivated only when all its rooms are inactive.</p>
        }
        @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || saving()"><app-busy [busy]="saving()" busyText="Saving…">Save</app-busy></button>
      </mat-dialog-actions>
    </form>
  `,
})
export class FloorDialogComponent extends SavingDialog<Floor> {
  readonly data = inject<FloorDialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject(MatDialogRef<FloorDialogComponent, Floor>);
  private readonly api = inject(AdminApiService);
  readonly form = inject(FormBuilder).nonNullable.group({
    name: [this.data.floor?.name ?? '', [Validators.required, Validators.maxLength(50)]],
    sortOrder: [this.data.floor?.sortOrder ?? 0, [Validators.required, Validators.min(0)]],
    active: [this.data.floor?.active ?? true],
  });

  save(): void {
    const v = this.form.getRawValue();
    const f = this.data.floor;
    const body = { name: v.name.trim(), sortOrder: v.sortOrder };
    this.persist(
      f ? this.api.updateFloor(f.id, { ...body, active: v.active, version: f.version }) : this.api.createFloor(this.data.buildingId, body),
      this.form,
    );
  }

  err(field: string): string | null {
    return serverError(this.form.get(field));
  }
}

// --------------------------------------------------------------------------- room

export interface RoomDialogData {
  floorId: number;
  room?: Room;
}

/**
 * Approved model: men's/women's dormitories have mats only; family rooms have beds only.
 * Stock applies to each night. The backend validates everything again.
 */
@Component({
  selector: 'app-room-dialog',
  standalone: true,
  imports: [...SHARED, MatSelectModule],
  template: `
    <h2 mat-dialog-title>{{ data.room ? 'Edit room ' + data.room.roomCode : 'Add room' }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()">
      <mat-dialog-content class="dialog-form">
        <mat-form-field appearance="outline">
          <mat-label>Room code</mat-label>
          <input matInput formControlName="roomCode" maxlength="30" cdkFocusInitial />
          @if (err('roomCode')) { <mat-error>{{ err('roomCode') }}</mat-error> }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Room type</mat-label>
          <mat-select formControlName="genderPolicy">
            <mat-option value="MALE">Men's dormitory (mats)</mat-option>
            <mat-option value="FEMALE">Women's dormitory (mats)</mat-option>
            <mat-option value="FAMILY">Family room (beds)</mat-option>
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Physical capacity (people)</mat-label>
          <input matInput type="number" formControlName="physicalCapacity" min="0" />
          @if (err('physicalCapacity')) { <mat-error>{{ err('physicalCapacity') }}</mat-error> }
        </mat-form-field>
        @if (isFamily()) {
          <mat-form-field appearance="outline">
            <mat-label>Beds (each night)</mat-label>
            <input matInput type="number" formControlName="bedStock" min="0" />
            @if (err('bedStock')) { <mat-error>{{ err('bedStock') }}</mat-error> }
          </mat-form-field>
        } @else {
          <mat-form-field appearance="outline">
            <mat-label>Mats (each night)</mat-label>
            <input matInput type="number" formControlName="matStock" min="0" />
            @if (err('matStock')) { <mat-error>{{ err('matStock') }}</mat-error> }
          </mat-form-field>
        }
        @if (overCapacity()) {
          <p class="form-error">Stock cannot exceed the physical capacity.</p>
        }
        <mat-form-field appearance="outline">
          <mat-label>Notes</mat-label>
          <textarea matInput formControlName="notes" maxlength="500" rows="2"></textarea>
        </mat-form-field>
        @if (data.room) {
          <mat-slide-toggle formControlName="active">Active</mat-slide-toggle>
          <mat-form-field appearance="outline">
            <mat-label>Reason for change</mat-label>
            <input matInput formControlName="reason" maxlength="500" />
            <mat-hint>Required when type, capacity, stock or status changes (audited).</mat-hint>
            @if (err('reason')) { <mat-error>{{ err('reason') }}</mat-error> }
          </mat-form-field>
        }
        @if (error()) { <p class="form-error" role="alert">{{ error() }}</p> }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button color="primary" type="submit" [disabled]="form.invalid || overCapacity() || needsReason() || saving()">
          <app-busy [busy]="saving()" busyText="Saving…">Save</app-busy>
        </button>
      </mat-dialog-actions>
    </form>
  `,
})
export class RoomDialogComponent extends SavingDialog<Room> implements OnInit {
  readonly data = inject<RoomDialogData>(MAT_DIALOG_DATA);
  protected readonly ref = inject(MatDialogRef<RoomDialogComponent, Room>);
  private readonly api = inject(AdminApiService);
  readonly form = inject(FormBuilder).nonNullable.group({
    roomCode: [this.data.room?.roomCode ?? '', [Validators.required, Validators.maxLength(30)]],
    genderPolicy: [(this.data.room?.genderPolicy ?? 'MALE') as GenderPolicy, Validators.required],
    physicalCapacity: [this.data.room?.physicalCapacity ?? 0, [Validators.required, Validators.min(0), Validators.max(1000)]],
    bedStock: [this.data.room?.bedStock ?? 0, [Validators.required, Validators.min(0), Validators.max(1000)]],
    matStock: [this.data.room?.matStock ?? 0, [Validators.required, Validators.min(0), Validators.max(1000)]],
    notes: [this.data.room?.notes ?? ''],
    active: [this.data.room?.active ?? true],
    reason: [''],
  });

  ngOnInit(): void {
    this.form.controls.genderPolicy.valueChanges.subscribe((policy) => {
      // Keep the unused stock type at 0 so the request matches the room model.
      if (policy === 'FAMILY') {
        this.form.controls.matStock.setValue(0);
      } else {
        this.form.controls.bedStock.setValue(0);
      }
    });
  }

  isFamily(): boolean {
    return this.form.controls.genderPolicy.value === 'FAMILY';
  }

  overCapacity(): boolean {
    const v = this.form.getRawValue();
    return Number(v.bedStock) + Number(v.matStock) > Number(v.physicalCapacity);
  }

  /** UX hint only; the backend requires the reason too. */
  needsReason(): boolean {
    const r = this.data.room;
    if (!r) {
      return false;
    }
    const v = this.form.getRawValue();
    const changed =
      v.genderPolicy !== r.genderPolicy ||
      Number(v.physicalCapacity) !== r.physicalCapacity ||
      Number(v.bedStock) !== r.bedStock ||
      Number(v.matStock) !== r.matStock ||
      v.active !== r.active;
    return changed && !v.reason.trim();
  }

  save(): void {
    const v = this.form.getRawValue();
    const body = {
      roomCode: v.roomCode.trim(),
      genderPolicy: v.genderPolicy,
      physicalCapacity: Number(v.physicalCapacity),
      bedStock: Number(v.bedStock),
      matStock: Number(v.matStock),
      notes: v.notes.trim() || null,
    };
    const r = this.data.room;
    this.persist(
      r
        ? this.api.updateRoom(r.id, { ...body, active: v.active, reason: v.reason.trim() || null, version: r.version })
        : this.api.createRoom(this.data.floorId, body),
      this.form,
    );
  }

  err(field: string): string | null {
    return serverError(this.form.get(field));
  }
}
