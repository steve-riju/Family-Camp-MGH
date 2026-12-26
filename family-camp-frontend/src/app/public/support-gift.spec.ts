import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';

import { apiErrorInterceptor } from '../core/api/api-error.interceptor';
import { AdminApiService } from '../admin/core/admin-api.service';
import { BookingDetail, CampSettings, ChangePreview } from '../admin/core/admin.models';
import { BookingEditComponent } from '../admin/bookings/booking-edit.component';
import { BookingDraftService } from './core/booking-draft.service';
import { GIFT_MAX_PAISE, parseGiftRupees } from './core/public-format';
import { BookingRequest, PublicCamp, Quote } from './core/public.models';
import { PUBLIC_FORM_FIELD_DEFAULTS } from './public.routes';
import { ReviewComponent } from './review/review.component';

/** V13: voluntary full accommodation payment (subsidy opt-out) and the gift offering. */

const CAMP: PublicCamp = {
  eventName: 'Family Camp 2027', eventDates: ['2027-01-15', '2027-01-16', '2027-01-17'],
  accommodationNights: ['2027-01-15', '2027-01-16'], registrationOpensAt: '', registrationClosesAt: '',
  registrationStatus: 'OPEN', registrationOpen: true, publicHelpPhone: null, publicHelpEmail: null,
  termsVersion: 'T1', childMaxAge: 12, holdMinutes: 5, languages: ['en', 'ta'], currency: 'INR',
};

const WITH_BED: BookingRequest = {
  primaryMobile: '98765 43210', confirmMobile: '98765 43210', additionalMobile: null, email: null, preferredLanguage: 'en',
  participants: [{
    fullName: 'Adult Bed', age: 30, gender: 'MALE', churchName: 'MGH', place: 'Madurai',
    attendanceDates: ['2027-01-15'], accommodationType: 'BED', matDormitory: null, accommodationNights: ['2027-01-15', '2027-01-16'],
    accommodationPreference: null,
  }],
};

const NO_STAY: BookingRequest = {
  ...WITH_BED,
  participants: [{ ...WITH_BED.participants[0], accommodationType: null, accommodationNights: [] }],
};

/** Adult bed 2 nights at the configured prices: 200 registration + 2 × (300 − 150). */
function quote(optOut: boolean, gift: number, stay = true): Quote {
  const gross = stay ? 60000 : 0;
  const available = stay ? 30000 : 0;
  const subsidy = optOut ? 0 : available;
  const waived = optOut && stay ? available : 0;
  const net = gross - subsidy;
  return {
    currency: 'INR', registrationTotal: 20000, accommodationGross: gross, accommodationSubsidy: subsidy,
    grossTotal: 20000 + gross, subsidyTotal: subsidy, payableTotal: 20000 + net + gift, allAvailable: true, availability: [],
    subsidyOptOut: optOut && stay, subsidyWaived: waived, subsidyAvailable: available, accommodationNet: net, giftAmount: gift,
    feesTotal: 20000 + net,
    participants: [{
      participantIndex: 0, ageCategory: 'ADULT', registrationFee: 20000, accommodationType: stay ? 'BED' : null,
      nightCount: stay ? 2 : 0, accommodationGross: gross, accommodationSubsidy: subsidy, accommodationSubsidyWaived: waived,
      accommodationNet: net, participantPayable: 20000 + net, lines: [],
    }],
  };
}

describe('V13 gift amount parsing', () => {
  it('turns rupees into whole paise without floating-point errors', () => {
    expect(parseGiftRupees('')).toEqual({ paise: 0 });
    expect(parseGiftRupees('500')).toEqual({ paise: 50000 });
    expect(parseGiftRupees('250.5')).toEqual({ paise: 25050 });
    expect(parseGiftRupees('0.29')).toEqual({ paise: 29 });
    expect(parseGiftRupees('1,000.10')).toEqual({ paise: 100010 });
    expect(parseGiftRupees(' ₹ 75 ')).toEqual({ paise: 7500 });
  });

  it('rejects negative, over-precise, malformed and absurd amounts', () => {
    for (const bad of ['-5', '1.234', 'abc', '1e3', '12.', '.5', '5-']) {
      expect(parseGiftRupees(bad)).withContext(bad).toEqual({ error: 'invalid' });
    }
    expect(parseGiftRupees(String(GIFT_MAX_PAISE / 100))).toEqual({ paise: GIFT_MAX_PAISE });
    expect(parseGiftRupees(String(GIFT_MAX_PAISE / 100 + 1))).toEqual({ error: 'tooLarge' });
  });
});

describe('V13 review page – support the camp', () => {
  let http: HttpTestingController;

  function create(request: BookingRequest, first: Quote) {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [ReviewComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideRouter([]), provideNoopAnimations(), PUBLIC_FORM_FIELD_DEFAULTS],
    });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(BookingDraftService).setRequest(request);
    const fixture = TestBed.createComponent(ReviewComponent);
    fixture.detectChanges();
    http.match('/api/v1/public/camp').forEach((r) => r.flush({ success: true, data: CAMP }));
    http.expectOne('/api/v1/public/booking-quotes').flush({ success: true, data: first });
    fixture.detectChanges();
    return fixture;
  }

  const text = (f: { nativeElement: HTMLElement }) => f.nativeElement.textContent ?? '';
  const payButton = (f: { nativeElement: HTMLElement }) => f.nativeElement.querySelector('button.cta') as HTMLButtonElement;

  it('offers the subsidy choice with the subsidised amount selected by default', async () => {
    const f = create(WITH_BED, quote(false, 0));
    await f.whenStable(); // ngModel writes its value asynchronously
    f.detectChanges();
    const radios = f.nativeElement.querySelectorAll('mat-radio-button');
    expect(radios.length).toBe(2);
    expect(radios[0].classList).toContain('mat-mdc-radio-checked');
    expect(text(f)).toContain('support.subsidyQuestion');
    expect(text(f)).not.toContain('support.optOutThanks');
    expect(text(f)).toContain('price.gift');
  });

  it('choosing the full amount asks the backend for a new total and thanks the family', () => {
    const f = create(WITH_BED, quote(false, 0));
    f.componentInstance.accepted = true;
    f.componentInstance.setOptOut(true);
    f.detectChanges();
    const req = http.expectOne('/api/v1/public/booking-quotes');
    expect(req.request.body.subsidyOptOut).toBeTrue();
    expect(payButton(f).disabled).withContext('no payment while the total is being updated').toBeTrue();
    expect(text(f)).toContain('support.updating');
    req.flush({ success: true, data: quote(true, 0) });
    f.detectChanges();
    expect(text(f)).toContain('support.optOutThanks');
    expect(text(f)).toContain('price.subsidyWaived');
    expect(text(f)).toContain('price.finalAccommodation');
    expect(payButton(f).disabled).toBeFalse();
    expect(TestBed.inject(BookingDraftService).request()!.subsidyOptOut).toBeTrue();
  });

  it('debounces the gift, sends paise and blocks payment until the backend total arrives', fakeAsync(() => {
    const f = create(WITH_BED, quote(false, 0));
    f.componentInstance.accepted = true;
    f.componentInstance.onGiftInput('250.50');
    f.detectChanges();
    http.expectNone('/api/v1/public/booking-quotes');
    expect(payButton(f).disabled).toBeTrue();
    tick(400);
    const req = http.expectOne('/api/v1/public/booking-quotes');
    expect(req.request.body.giftPaise).toBe(25050);
    req.flush({ success: true, data: quote(false, 25050) });
    f.detectChanges();
    expect(text(f)).toContain('support.giftThanks');
    expect(payButton(f).disabled).toBeFalse();
  }));

  it('an invalid gift shows a message, sends nothing and blocks payment', fakeAsync(() => {
    const f = create(WITH_BED, quote(false, 0));
    f.componentInstance.accepted = true;
    f.componentInstance.onGiftInput('-20');
    f.detectChanges();
    tick(1000);
    http.expectNone('/api/v1/public/booking-quotes');
    expect(text(f)).toContain('support.giftInvalid');
    expect(payButton(f).disabled).toBeTrue();
    f.componentInstance.onGiftInput('12.345');
    f.detectChanges();
    expect(text(f)).toContain('support.giftInvalid');
  }));

  it('a failed update keeps payment blocked and offers a retry', () => {
    const f = create(WITH_BED, quote(false, 0));
    f.componentInstance.accepted = true;
    f.componentInstance.setOptOut(true);
    http.expectOne('/api/v1/public/booking-quotes').error(new ProgressEvent('error'), { status: 0 });
    f.detectChanges();
    expect(text(f)).toContain('support.totalNotUpdated');
    expect(payButton(f).disabled).toBeTrue();
    f.componentInstance.requote();
    http.expectOne('/api/v1/public/booking-quotes').flush({ success: true, data: quote(true, 0) });
    f.detectChanges();
    expect(payButton(f).disabled).toBeFalse();
  });

  it('without accommodation there is no subsidy choice, only the gift', () => {
    const f = create(NO_STAY, quote(false, 0, false));
    expect(f.nativeElement.querySelectorAll('mat-radio-button').length).toBe(0);
    expect(text(f)).not.toContain('support.subsidyQuestion');
    expect(text(f)).toContain('support.giftQuestion');
  });

  it('the booking request carries the choices the shown total was calculated for', () => {
    const f = create(WITH_BED, quote(false, 0));
    f.componentInstance.setOptOut(true);
    http.expectOne('/api/v1/public/booking-quotes').flush({ success: true, data: quote(true, 0) });
    f.componentInstance.accepted = true;
    f.componentInstance.pay();
    const req = http.expectOne('/api/v1/public/bookings');
    expect(req.request.body.subsidyOptOut).toBeTrue();
    expect(req.request.body.giftPaise).toBeUndefined();
    expect(req.request.body.termsAccepted).toBeTrue();
  });
});

describe('V13 admin booking edit – subsidy and gift', () => {
  const BOOKING = {
    reference: 'FC27-ABC234', bookingStatus: 'CONFIRMED', version: 2,
    totals: { revision: 1, registration: 20000, accommodationGross: 60000, accommodationSubsidy: 0, payable: 105050,
      subsidyOptOut: true, subsidyWaived: 30000, accommodationNet: 60000, gift: 25050, feesTotal: 80000 },
    participants: [{ id: 11, fullName: 'Ravi', age: 40, ageCategory: 'ADULT', gender: 'MALE', churchName: 'MGH', place: 'Madurai',
      status: 'ACTIVE', attendanceDates: ['2027-01-15'], accommodationType: 'BED', matDormitory: null, accommodationPreference: null,
      nights: [{ night: '2027-01-15', type: 'BED', pool: 'FAMILY', status: 'CONFIRMED', room: null }], charge: null }],
  } as unknown as BookingDetail;
  const PREVIEW: ChangePreview = { previousPayable: 105050, revisedPayable: 50000, difference: -55050,
    settlement: 'PENDING_REFUND', changes: [], roomsReleased: [], unavailable: [], canApply: true };

  function create() {
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBooking', 'getSettings', 'previewBookingEdit']);
    api.getBooking.and.returnValue(of(BOOKING));
    api.getSettings.and.returnValue(of({ campDates: ['2027-01-15'], accommodationNights: ['2027-01-15'] } as CampSettings));
    api.previewBookingEdit.and.returnValue(of(PREVIEW));
    TestBed.configureTestingModule({
      imports: [BookingEditComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(BookingEditComponent);
    f.componentRef.setInput('reference', 'FC27-ABC234');
    f.detectChanges();
    return { f, api };
  }

  it('starts from the saved choice and gift and sends them with the edit', () => {
    const { f, api } = create();
    const c = f.componentInstance;
    expect(c.body().subsidyOptOut).toBeTrue();
    expect(c.body().giftPaise).toBe(25050);
    c.form.patchValue({ subsidyOptOut: false, gift: '0' });
    c.preview();
    expect(api.previewBookingEdit.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({ subsidyOptOut: false, giftPaise: 0 }));
  });

  it('refuses a malformed gift before asking the server', () => {
    const { f, api } = create();
    const c = f.componentInstance;
    for (const bad of ['-1', '10.555', 'ten']) {
      c.form.patchValue({ gift: bad });
      c.preview();
      expect(api.previewBookingEdit).withContext(bad).not.toHaveBeenCalled();
    }
    expect(c.error()).toBe('Check the highlighted fields.');
  });
});
