import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Router, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { BookingDetail, CampSettings, ChangePreview } from '../core/admin.models';
import { BookingEditComponent } from './booking-edit.component';
import { CancelBookingDialogComponent } from './cancel-booking-dialog.component';

const BOOKING = {
  reference: 'FC27-ABC234', bookingStatus: 'CONFIRMED', version: 3,
  totals: { revision: 1, registration: 40000, accommodationGross: 10000, accommodationSubsidy: 0, payable: 75050,
    subsidyOptOut: true, subsidyWaived: 10000, accommodationNet: 10000, gift: 25050, feesTotal: 50000 },
  participants: [
    { id: 11, fullName: 'Ravi', age: 40, ageCategory: 'ADULT', gender: 'MALE', churchName: 'MGH', place: 'Madurai', status: 'ACTIVE',
      attendanceDates: ['2027-01-15', '2027-01-16'], accommodationType: 'MAT', matDormitory: 'MALE', accommodationPreference: null,
      nights: [{ night: '2027-01-15', type: 'MAT', pool: 'MALE', status: 'CONFIRMED', room: null },
        { night: '2027-01-16', type: 'MAT', pool: 'MALE', status: 'CANCELLED', room: null }], charge: null },
    { id: 12, fullName: 'Old', age: 70, ageCategory: 'ADULT', gender: 'MALE', churchName: 'MGH', place: 'Madurai', status: 'CANCELLED',
      attendanceDates: [], accommodationType: null, matDormitory: null, accommodationPreference: null, nights: [], charge: null },
    { id: 13, fullName: 'Anu', age: 35, ageCategory: 'ADULT', gender: 'FEMALE', churchName: 'MGH', place: 'Madurai', status: 'ACTIVE',
      attendanceDates: ['2027-01-15'], accommodationType: null, matDormitory: null, accommodationPreference: null, nights: [], charge: null },
  ],
} as unknown as BookingDetail;

const SETTINGS = {
  campDates: ['2027-01-15', '2027-01-16', '2027-01-17'], accommodationNights: ['2027-01-15', '2027-01-16'],
} as CampSettings;

const PREVIEW: ChangePreview = {
  previousPayable: 60000, revisedPayable: 90000, difference: 30000, settlement: 'PENDING_COLLECTION',
  changes: ['Anu: accommodation no accommodation → Bed, family room (15 Jan, 16 Jan)'], roomsReleased: [], unavailable: [], canApply: true,
};

describe('BookingEditComponent', () => {
  let api: jasmine.SpyObj<AdminApiService>;

  function create() {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBooking', 'getSettings', 'previewBookingEdit', 'editBooking', 'revealContact']);
    api.getBooking.and.returnValue(of(BOOKING));
    api.getSettings.and.returnValue(of(SETTINGS));
    api.previewBookingEdit.and.returnValue(of(PREVIEW));
    api.editBooking.and.returnValue(of({ modificationId: 1, difference: 30000, settlement: 'PENDING_COLLECTION', preview: PREVIEW }));
    TestBed.configureTestingModule({
      imports: [BookingEditComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(BookingEditComponent);
    f.componentRef.setInput('reference', 'FC27-ABC234');
    f.detectChanges();
    return f;
  }

  it('loads active participants with their live nights and keeps contact unchanged by default', () => {
    const c = create().componentInstance;
    const body = c.body();
    expect(body.version).toBe(3);
    expect(body.participants.map((p) => p.participantId)).toEqual([11, 13]);
    expect(body.participants[0].accommodationNights).toEqual(['2027-01-15']);
    expect(body.participants[1].accommodationType).toBeNull();
    expect([body.primaryMobile, body.additionalMobile, body.email]).toEqual([null, null, null]);
    expect(api.revealContact).not.toHaveBeenCalled();
  });

  it('saves only what was previewed, with a reason', () => {
    const f = create();
    const c = f.componentInstance;
    const anu = c.people.at(1);
    anu.patchValue({ stay: 'BED' });
    c.stayChanged(anu);
    expect(anu.value.accommodationNights).toEqual(['2027-01-15', '2027-01-16']);
    expect(c.canSave()).toBeFalse();

    c.preview();
    f.detectChanges();
    expect(api.previewBookingEdit.calls.mostRecent().args[1].participants[1].accommodationType).toBe('BED');
    expect((f.nativeElement as HTMLElement).textContent).toContain('₹300.00 to collect');
    expect(c.canSave()).toBeFalse(); // no reason yet

    c.form.controls.reason.setValue('Family asked');
    expect(c.canSave()).toBeFalse(); // the reason is part of the body: preview again
    c.preview();
    expect(c.canSave()).toBeTrue();

    anu.patchValue({ fullName: 'Anu P' });
    expect(c.canSave()).toBeFalse();
    expect(c.previewStale()).toBeTrue();
    c.preview();

    const nav = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    c.save();
    expect(api.editBooking).toHaveBeenCalledWith('FC27-ABC234', jasmine.objectContaining({ reason: 'Family asked', version: 3 }));
    expect(nav).toHaveBeenCalledWith(['/admin/bookings', 'FC27-ABC234']);
  });

  it('adds a new participant without an id and lets it be removed again', () => {
    const c = create().componentInstance;
    c.addPerson();
    expect(c.body().participants[2].participantId).toBeNull();
    expect(c.body().participants[2].attendanceDates).toEqual(SETTINGS.campDates);
    c.removePerson(2);
    expect(c.body().participants.length).toBe(2);
  });
});

describe('CancelBookingDialogComponent', () => {
  it('previews before cancelling the chosen participants and closes with the result', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['previewCancellation', 'cancelBooking']);
    const preview: ChangePreview = { ...PREVIEW, revisedPayable: 30000, difference: -30000, settlement: 'PENDING_REFUND', changes: ['Cancel Ravi'] };
    api.previewCancellation.and.returnValue(of(preview));
    api.cancelBooking.and.returnValue(of({ modificationId: 2, difference: -30000, settlement: 'PENDING_REFUND', preview }));
    const close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [CancelBookingDialogComponent],
      providers: [provideNoopAnimations(), { provide: AdminApiService, useValue: api }, { provide: MAT_DIALOG_DATA, useValue: BOOKING },
        { provide: MatDialogRef, useValue: { close } }],
    });
    const f = TestBed.createComponent(CancelBookingDialogComponent);
    const c = f.componentInstance;
    f.detectChanges();
    expect(c.active.map((p) => p.id)).toEqual([11, 13]);

    c.whole = false;
    c.pick(11);
    c.reason = 'Cannot come';
    c.runPreview();
    f.detectChanges();
    expect(api.previewCancellation).toHaveBeenCalledWith('FC27-ABC234', { version: 3, reason: 'Cannot come', participantIds: [11] });
    expect((f.nativeElement as HTMLElement).textContent).toContain('₹300.00 to refund');

    c.apply();
    expect(api.cancelBooking).toHaveBeenCalledWith('FC27-ABC234', { version: 3, reason: 'Cannot come', participantIds: [11] });
    expect(close).toHaveBeenCalled();
  });
});
