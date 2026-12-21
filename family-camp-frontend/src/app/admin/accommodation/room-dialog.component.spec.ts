import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { Room } from '../core/admin.models';
import { RoomDialogComponent, RoomDialogData } from './accommodation-dialogs';

const room: Room = {
  id: 7,
  floorId: 2,
  roomCode: 'M1',
  genderPolicy: 'MALE',
  accommodationType: 'MAT',
  physicalCapacity: 12,
  bedStock: 0,
  matStock: 10,
  active: true,
  notes: null,
  version: 5,
};

describe('RoomDialogComponent', () => {
  let api: jasmine.SpyObj<AdminApiService>;
  let ref: jasmine.SpyObj<MatDialogRef<RoomDialogComponent>>;

  function create(data: RoomDialogData): RoomDialogComponent {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['createRoom', 'updateRoom']);
    ref = jasmine.createSpyObj<MatDialogRef<RoomDialogComponent>>('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [RoomDialogComponent],
      providers: [
        provideNoopAnimations(),
        { provide: AdminApiService, useValue: api },
        { provide: MatDialogRef, useValue: ref },
        { provide: MAT_DIALOG_DATA, useValue: data },
      ],
    });
    const fixture = TestBed.createComponent(RoomDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  it('keeps the unused stock type at zero when the room type changes', () => {
    const c = create({ floorId: 2 });
    c.form.patchValue({ matStock: 8 });
    c.form.controls.genderPolicy.setValue('FAMILY');
    expect(c.form.controls.matStock.value).toBe(0);
    expect(c.isFamily()).toBeTrue();
  });

  it('flags stock above physical capacity', () => {
    const c = create({ floorId: 2 });
    c.form.patchValue({ physicalCapacity: 4, matStock: 5 });
    expect(c.overCapacity()).toBeTrue();
  });

  it('asks for a reason only when inventory-relevant fields change', () => {
    const c = create({ floorId: 2, room });
    c.form.patchValue({ notes: 'near stairs' });
    expect(c.needsReason()).toBeFalse();
    c.form.patchValue({ matStock: 6 });
    expect(c.needsReason()).toBeTrue();
    c.form.patchValue({ reason: 'Fewer mats' });
    expect(c.needsReason()).toBeFalse();
  });

  it('sends the update with version and reason, then closes with the saved room', () => {
    const c = create({ floorId: 2, room });
    const saved = { ...room, matStock: 6, version: 6 };
    api.updateRoom.and.returnValue(of(saved));
    c.form.patchValue({ matStock: 6, reason: 'Fewer mats' });
    c.save();
    expect(api.updateRoom).toHaveBeenCalledWith(7, jasmine.objectContaining({ matStock: 6, reason: 'Fewer mats', version: 5, active: true }));
    expect(ref.close).toHaveBeenCalledWith(saved);
  });
});
