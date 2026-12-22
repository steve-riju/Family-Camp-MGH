import { HttpResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { AllocationQueuePage, RoomOption } from '../core/admin.models';
import { AllocationComponent } from './allocation.component';
import { RoomDialogComponent, RoomDialogData } from './room-dialog.component';

const PAGE: AllocationQueuePage = {
  total: 2, page: 0, size: 25, counts: { waiting: 3, allocated: 1 },
  items: [
    { participantId: 1, fullName: 'Anita Paul', age: 40, ageCategory: 'ADULT', gender: 'FEMALE', churchName: 'Grace', place: 'Madurai',
      bookingReference: 'FC27-ABC234', accommodationType: 'BED', pool: 'FAMILY', preference: 'Ground floor please',
      nights: [
        { accommodationNightId: 11, night: '2027-01-15', allocationId: 5, allocationVersion: 0, roomId: 3, roomLabel: 'Block A / Ground / F1' },
        { accommodationNightId: 12, night: '2027-01-16', allocationId: null, allocationVersion: null, roomId: null, roomLabel: null },
      ] },
    { participantId: 2, fullName: 'Ravi Paul', age: 42, ageCategory: 'ADULT', gender: 'MALE', churchName: 'Grace', place: 'Madurai',
      bookingReference: 'FC27-ABC234', accommodationType: 'BED', pool: 'FAMILY', preference: null,
      nights: [
        { accommodationNightId: 21, night: '2027-01-15', allocationId: null, allocationVersion: null, roomId: null, roomLabel: null },
        { accommodationNightId: 22, night: '2027-01-16', allocationId: null, allocationVersion: null, roomId: null, roomLabel: null },
      ] },
  ],
};

const ROOMS: RoomOption[] = [
  { roomId: 3, building: 'Block A', floor: 'Ground', roomCode: 'F1', label: 'Block A / Ground / F1', genderPolicy: 'FAMILY',
    physicalCapacity: 4, stock: 4, notes: null,
    nights: [{ night: '2027-01-15', allocated: 1, remaining: 3 }, { night: '2027-01-16', allocated: 0, remaining: 4 }] },
  { roomId: 4, building: 'Block A', floor: 'Ground', roomCode: 'F2', label: 'Block A / Ground / F2', genderPolicy: 'FAMILY',
    physicalCapacity: 1, stock: 1, notes: 'Near the hall',
    nights: [{ night: '2027-01-15', allocated: 0, remaining: 1 }, { night: '2027-01-16', allocated: 1, remaining: 0 }] },
];

describe('AllocationComponent', () => {
  it('lists people per night with their rooms and warns when only one night has a room', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getAllocationQueue']);
    api.getAllocationQueue.and.returnValue(of(PAGE));
    TestBed.configureTestingModule({
      imports: [AllocationComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(AllocationComponent);
    f.detectChanges();
    expect(api.getAllocationQueue).toHaveBeenCalledWith({ show: 'waiting', pool: '', night: '', q: '' }, 0, 25);
    const people = (f.nativeElement as HTMLElement).querySelectorAll('.al-person');
    expect(people.length).toBe(2);
    expect(people[0].textContent).toContain('Block A / Ground / F1');
    expect(people[0].textContent).toContain('Only one of two nights has a room');
    expect(people[0].textContent).toContain('Ground floor please');
    expect(people[1].textContent).not.toContain('Only one of two');
    expect((f.nativeElement as HTMLElement).textContent).toContain('3 nights waiting');
  });
});

describe('RoomDialogComponent', () => {
  function setup(data: RoomDialogData) {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getAllocationRooms']);
    api.getAllocationRooms.and.returnValue(of(ROOMS));
    const ref = jasmine.createSpyObj<MatDialogRef<RoomDialogComponent>>('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [RoomDialogComponent],
      providers: [provideNoopAnimations(), { provide: AdminApiService, useValue: api },
        { provide: MAT_DIALOG_DATA, useValue: data }, { provide: MatDialogRef, useValue: ref }],
    });
    const f = TestBed.createComponent(RoomDialogComponent);
    f.detectChanges();
    return { f, ref, api };
  }

  it('offers only rooms with enough free places for every selected night, and sends the ticked nights', () => {
    const { f, ref, api } = setup({ mode: 'assign', type: 'BED', pool: 'FAMILY', title: 'Assign', candidates: [
      { accommodationNightId: 21, name: 'Ravi Paul', night: '2027-01-15', checked: true },
      { accommodationNightId: 22, name: 'Ravi Paul', night: '2027-01-16', checked: true },
      { accommodationNightId: 12, name: 'Anita Paul', night: '2027-01-16', checked: false },
    ] });
    const c = f.componentInstance;
    expect(api.getAllocationRooms).toHaveBeenCalledWith('FAMILY');
    expect(c.fits(ROOMS[0])).toBeTrue();
    expect(c.fits(ROOMS[1])).toBeFalse(); // full on 16 Jan

    c.toggle(22, false); // only 15 Jan now: F2 has a place
    expect(c.fits(ROOMS[1])).toBeTrue();
    c.toggle(22, true);
    c.toggle(12, true);
    c.roomId = 3;
    c.submit();
    expect(ref.close).toHaveBeenCalledWith({ roomId: 3, accommodationNightIds: [21, 22, 12], text: '' });
  });

  it('needs a reason to move and never offers the current room', () => {
    const { f, ref } = setup({ mode: 'move', type: 'BED', pool: 'FAMILY', title: 'Move', currentRoomId: 3, candidates: [
      { accommodationNightId: 11, name: 'Anita Paul', night: '2027-01-15', checked: true },
    ] });
    const c = f.componentInstance;
    expect(c.fits(ROOMS[0])).toBeFalse();
    c.roomId = 4;
    expect(c.canSubmit()).toBeFalse();
    c.text = 'Quieter room';
    c.submit();
    expect(ref.close).toHaveBeenCalledWith({ roomId: 4, accommodationNightIds: [11], text: 'Quieter room' });
  });
});

describe('AllocationComponent export', () => {
  it('downloads the room allocation list with the current filters', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getAllocationQueue', 'exportReport']);
    api.getAllocationQueue.and.returnValue(of(PAGE));
    api.exportReport.and.returnValue(of(new HttpResponse<Blob>({ body: new Blob(['x']) })));
    TestBed.configureTestingModule({
      imports: [AllocationComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(AllocationComponent);
    f.detectChanges();
    spyOn(URL, 'createObjectURL').and.returnValue('blob:x');
    spyOn(HTMLAnchorElement.prototype, 'click');
    f.componentInstance.filters = { show: 'waiting', pool: 'MALE', night: '2027-01-15', q: 'ravi' };
    f.componentInstance.download('xlsx');
    expect(api.exportReport).toHaveBeenCalledWith('allocations',
      { accommodation: 'MAT_MALE', night: '2027-01-15', q: 'ravi' }, 'xlsx');
  });
});
