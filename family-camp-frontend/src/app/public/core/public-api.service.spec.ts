import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { BookingDraftService } from './booking-draft.service';
import { PublicApiService } from './public-api.service';
import { BookingRequest } from './public.models';

const request: BookingRequest = {
  primaryMobile: '9876543210', confirmMobile: '9876543210', additionalMobile: null, email: null,
  preferredLanguage: 'en', participants: [],
};

describe('PublicApiService and BookingDraftService', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('sends the Idempotency-Key header and unwraps the envelope', () => {
    let reference = '';
    TestBed.inject(PublicApiService).createBooking(request, 'key-1234567890abcdef').subscribe((c) => (reference = c.bookingReference));
    const req = http.expectOne('/api/v1/public/bookings');
    expect(req.request.method).toBe('POST');
    expect(req.request.headers.get('Idempotency-Key')).toBe('key-1234567890abcdef');
    req.flush({ success: true, data: { bookingReference: 'FC27-ABCDEF' } });
    expect(reference).toBe('FC27-ABCDEF');
  });

  it('unwraps lookup results', () => {
    let count = -1;
    TestBed.inject(PublicApiService).lookup('+919876543210').subscribe((list) => (count = list.length));
    const req = http.expectOne('/api/v1/public/bookings/lookup');
    expect(req.request.body).toEqual({ mobile: '+919876543210' });
    req.flush({ success: true, data: { bookings: [] } });
    expect(count).toBe(0);
  });

  it('reuses the idempotency key for an unchanged body and issues a new one when it changes', () => {
    const draft = TestBed.inject(BookingDraftService);
    const k1 = draft.idempotencyKeyFor(request);
    expect(draft.idempotencyKeyFor({ ...request })).toBe(k1);
    expect(k1.length).toBeGreaterThanOrEqual(16);
    expect(draft.idempotencyKeyFor({ ...request, email: 'a@b.in' })).not.toBe(k1);
  });

  it('keeps the draft for the tab and clears it', () => {
    const draft = TestBed.inject(BookingDraftService);
    draft.setRequest(request);
    expect(JSON.parse(sessionStorage.getItem('fc.booking')!).request.primaryMobile).toBe('9876543210');
    draft.clear();
    expect(draft.request()).toBeNull();
    expect(sessionStorage.getItem('fc.booking')).toBeNull();
  });
});
