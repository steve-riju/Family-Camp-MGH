import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';

import { AdminApiService, bookingParams } from '../core/admin-api.service';
import { BookingDetail, BookingPage } from '../core/admin.models';
import { BookingDetailComponent } from './booking-detail.component';
import { BookingsListComponent } from './bookings-list.component';

const PAGE: BookingPage = {
  total: 1, page: 0, size: 25,
  items: [{
    reference: 'FC27-ABC234', bookingStatus: 'CONFIRMED', paymentStatus: 'PAID', maskedMobile: '+91 ••••••3210',
    leadName: 'Anita Paul', leadChurch: 'Grace Church', leadPlace: 'Madurai', participants: 2, adults: 1, children: 1,
    accommodationNights: 2, payable: 60000, paid: 60000, openReview: false, createdAt: '2026-12-22T10:00:00+05:30',
    confirmedAt: '2026-12-22T10:03:00+05:30',
  }],
};

describe('bookingParams', () => {
  it('sends only filters that are set', () => {
    const p = bookingParams({ q: 'anita', status: '', includeUnpaid: false, accommodation: 'BED', night: '' });
    expect(p.keys()).toEqual(['q', 'accommodation']);
    expect(bookingParams({ includeUnpaid: true }).get('includeUnpaid')).toBe('true');
  });
});

describe('BookingsListComponent', () => {
  let fixture: ComponentFixture<BookingsListComponent>;
  let api: jasmine.SpyObj<AdminApiService>;
  let query: BehaviorSubject<ReturnType<typeof convertToParamMap>>;

  beforeEach(() => {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBookings']);
    api.getBookings.and.returnValue(of(PAGE));
    query = new BehaviorSubject(convertToParamMap({ q: 'grace', status: 'CONFIRMED', page: '2' }));
    TestBed.configureTestingModule({
      imports: [BookingsListComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api },
        { provide: ActivatedRoute, useValue: { queryParamMap: query.asObservable() } }],
    });
    fixture = TestBed.createComponent(BookingsListComponent);
    fixture.detectChanges();
  });

  it('loads using the filters from the URL and shows masked rows', () => {
    const [filters, page, size] = api.getBookings.calls.mostRecent().args;
    expect(filters.q).toBe('grace');
    expect(filters.status).toBe('CONFIRMED');
    expect(page).toBe(2);
    expect(size).toBe(25);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('FC27-ABC234');
    expect(el.textContent).toContain('+91 ••••••3210');
    expect(el.textContent).toContain('Anita Paul');
    expect(el.textContent).toContain('1 booking');
  });

  it('never asks for unpaid checkouts alongside an explicit unpaid-only status', () => {
    fixture.componentInstance.form.patchValue({ status: 'PENDING_PAYMENT', includeUnpaid: true }, { emitEvent: false });
    expect(fixture.componentInstance.filters().includeUnpaid).toBeFalse();
  });

  it('debounces typing in the search box before changing the URL', fakeAsync(() => {
    const nav = spyOn(fixture.componentInstance, 'applyFilters').and.callThrough();
    fixture.componentInstance.form.controls.q.setValue('ravi');
    tick(100);
    expect(nav).not.toHaveBeenCalled();
    tick(300);
    expect(nav).toHaveBeenCalledTimes(1);
  }));
});

describe('BookingDetailComponent', () => {
  const DETAIL = {
    reference: 'FC27-ABC234', bookingStatus: 'CONFIRMED', paymentStatus: 'PAID', maskedMobile: '+91 ••••••3210',
    maskedAdditionalMobile: null, maskedEmail: 'an•••@example.com', preferredLanguage: 'en', termsVersion: 'T1',
    termsAcceptedAt: null, createdAt: '2026-12-22T10:00:00+05:30', updatedAt: '2026-12-22T10:03:00+05:30',
    confirmedAt: null, cancelledAt: null, version: 1,
    totals: { revision: 1, registration: 30000, accommodationGross: 60000, accommodationSubsidy: 30000, payable: 60000,
      subsidyOptOut: false, subsidyWaived: 0, accommodationNet: 30000, gift: 0, feesTotal: 60000 },
    financials: { captured: 60000, manualCollected: 0, refunded: 0, balance: 0 },
    participants: [], paymentAttempts: [], reviewCases: [], refunds: [], manualCollections: [], emails: [], modifications: [], duplicates: [], history: [],
  } as BookingDetail;

  it('keeps contact masked until the admin asks, then shows the revealed details', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBooking', 'revealContact']);
    api.getBooking.and.returnValue(of(DETAIL));
    api.revealContact.and.returnValue(of({ primaryMobile: '+919876543210', additionalMobile: null, email: 'anita@example.com' }));
    TestBed.configureTestingModule({
      imports: [BookingDetailComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(BookingDetailComponent);
    f.componentRef.setInput('reference', 'FC27-ABC234');
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('+91 ••••••3210');
    expect(el.textContent).not.toContain('9876543210');
    expect(el.textContent).toContain('Settled');
    expect(api.revealContact).not.toHaveBeenCalled();

    const show = Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Show full contact details'))!;
    show.click();
    f.detectChanges();
    expect(api.revealContact).toHaveBeenCalledWith('FC27-ABC234');
    expect(el.textContent).toContain('+919876543210');
    expect(el.textContent).toContain('anita@example.com');
  });

  it('shows duplicate warnings on the matching participant and dismisses them with a reason', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBooking', 'dismissDuplicate']);
    api.getBooking.and.returnValue(of({ ...DETAIL,
      participants: [{ id: 5, fullName: 'Ravi Kumar', age: 40, ageCategory: 'ADULT', gender: 'MALE', churchName: 'MGH', place: 'Madurai',
        status: 'ACTIVE', attendanceDates: [], accommodationType: null, matDormitory: null, accommodationPreference: null, nights: [], charge: null }],
      duplicates: [{ participantId: 5, participantName: 'Ravi Kumar', otherParticipantId: 9, otherName: 'ravi kumar', otherAge: 41,
        otherChurch: 'MGH', otherPlace: 'Madurai', otherReference: 'FC27-XYZ789', otherBookingStatus: 'CONFIRMED' }] } as BookingDetail));
    api.dismissDuplicate.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      imports: [BookingDetailComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(BookingDetailComponent);
    f.componentRef.setInput('reference', 'FC27-ABC234');
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Possible duplicate');
    expect(el.textContent).toContain('FC27-XYZ789');
    spyOn(TestBed.inject(MatDialog), 'open').and.returnValue({ afterClosed: () => of('Father and son') } as MatDialogRef<unknown>);
    f.componentInstance.notDuplicate(f.componentInstance.duplicatesOf(5)[0]);
    expect(api.dismissDuplicate).toHaveBeenCalledWith({ participantId: 5, otherParticipantId: 9, reason: 'Father and son' });
  });

  it('offers edit and cancel only on confirmed bookings and lists recorded differences', () => {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBooking']);
    api.getBooking.and.returnValue(of({ ...DETAIL, modifications: [{
      id: 7, type: 'CANCEL_PARTICIPANTS', reason: 'Cannot come', previousPayable: 60000, revisedPayable: 45000, difference: -15000,
      settlementStatus: 'PENDING_REFUND', outstanding: 5000, settlementNote: null, modifiedBy: 'Admin',
      createdAt: '2026-12-22T11:00:00+05:30', settledAt: null, version: 1,
    }] } as BookingDetail));
    TestBed.configureTestingModule({
      imports: [BookingDetailComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(BookingDetailComponent);
    f.componentRef.setInput('reference', 'FC27-ABC234');
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Edit booking');
    expect(el.textContent).toContain('Participants cancelled');
    expect(el.textContent).toContain('₹50.00 to refund');
    expect(el.textContent).toContain('Record refund');

    api.getBooking.and.returnValue(of({ ...DETAIL, bookingStatus: 'CANCELLED' } as BookingDetail));
    f.componentInstance.load();
    f.detectChanges();
    expect(el.textContent).not.toContain('Edit booking');
  });
});
