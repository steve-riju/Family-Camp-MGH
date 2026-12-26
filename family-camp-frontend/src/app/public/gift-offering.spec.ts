import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { apiErrorInterceptor } from '../core/api/api-error.interceptor';
import { GiftOfferingService, OFFERING_MIN_PAISE, parseOfferingRupees, receiptRoute } from './core/gift-offering.service';
import { GiftOffering, PublicCamp } from './core/public.models';
import { RazorpayCheckoutService } from './core/razorpay-checkout.service';
import { GiftOfferingComponent } from './gift/gift-offering.component';
import { GiftReceiptComponent } from './gift/gift-receipt.component';
import { HomeComponent } from './home/home.component';
import { PUBLIC_FORM_FIELD_DEFAULTS } from './public.routes';

/** V14 standalone gift offerings (no booking): landing call-out, form, Razorpay hand-off and receipt. */

const CAMP: PublicCamp = {
  eventName: 'Family Camp 2027', eventDates: ['2027-01-15', '2027-01-16', '2027-01-17'],
  accommodationNights: ['2027-01-15', '2027-01-16'], registrationOpensAt: '', registrationClosesAt: '',
  registrationStatus: 'OPEN', registrationOpen: true, publicHelpPhone: null, publicHelpEmail: null,
  termsVersion: 'T1', childMaxAge: 12, holdMinutes: 5, languages: ['en', 'ta'], currency: 'INR',
};
const TOKEN = 'T'.repeat(43);

function offering(status: GiftOffering['status'], extra: Partial<GiftOffering> = {}): GiftOffering {
  const paid = status === 'SUCCESSFUL';
  return {
    receiptNumber: 'GIFT27-7K4M9P', accessToken: TOKEN, status, amountPaise: 50000, currency: 'INR',
    razorpay: paid || status === 'REFUNDED' ? null : { keyId: 'rzp_test_x', orderId: 'order_1' },
    receipt: paid ? {
      eventName: 'Family Camp 2027', receiptNumber: 'GIFT27-7K4M9P', contributorName: 'Grace Paul',
      contributorMobile: '+919876543210', contributorEmail: 'grace@example.com', amountPaise: 50000, currency: 'INR',
      paidAt: '2026-12-26T18:30:00+05:30', paymentReference: 'pay_ABC', refundedPaise: 0,
    } : null,
    ...extra,
  };
}

describe('V14 offering amount parsing', () => {
  it('requires at least ₹1 and turns rupees into whole paise', () => {
    expect(parseOfferingRupees('')).toEqual({ error: 'required' });
    expect(parseOfferingRupees('0')).toEqual({ error: 'tooSmall' });
    expect(parseOfferingRupees('0.50')).toEqual({ error: 'tooSmall' });
    expect(parseOfferingRupees('1')).toEqual({ paise: OFFERING_MIN_PAISE });
    expect(parseOfferingRupees('1,250.50')).toEqual({ paise: 125050 });
    for (const bad of ['-5', '10.123', 'abc', '1e3']) {
      expect(parseOfferingRupees(bad)).withContext(bad).toEqual({ error: 'invalid' });
    }
    expect(parseOfferingRupees('10000001')).toEqual({ error: 'tooLarge' });
  });

  it('keeps the receipt secret in the URL fragment, never in the path or query', () => {
    expect(receiptRoute({ receiptNumber: 'GIFT27-7K4M9P', accessToken: TOKEN }))
      .toEqual({ commands: ['/gift-offering/receipt', 'GIFT27-7K4M9P'], fragment: 't=' + TOKEN });
  });
});

describe('V14 landing page call-out', () => {
  it('links to the gift offering page without starting a booking', () => {
    TestBed.configureTestingModule({
      imports: [HomeComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(), provideRouter([])],
    });
    const f = TestBed.createComponent(HomeComponent);
    f.detectChanges();
    const cta = (f.nativeElement as HTMLElement).querySelector('[data-testid="gift-cta"]')!;
    expect(cta.textContent).toContain('home.gift.title');
    expect(cta.textContent).toContain('home.gift.text');
    expect(cta.querySelector('a')!.getAttribute('href')).toBe('/gift-offering');
  });
});

describe('V14 gift offering form', () => {
  let http: HttpTestingController;
  let razorpay: jasmine.SpyObj<RazorpayCheckoutService>;
  let router: Router;

  function create(): ComponentFixture<GiftOfferingComponent> {
    sessionStorage.clear();
    razorpay = jasmine.createSpyObj<RazorpayCheckoutService>('RazorpayCheckoutService', ['open']);
    TestBed.configureTestingModule({
      imports: [GiftOfferingComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideRouter([]), provideNoopAnimations(), PUBLIC_FORM_FIELD_DEFAULTS,
        { provide: RazorpayCheckoutService, useValue: razorpay }],
    });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    const f = TestBed.createComponent(GiftOfferingComponent);
    f.detectChanges();
    http.match('/api/v1/public/camp').forEach((r) => r.flush({ success: true, data: CAMP }));
    return f;
  }

  function fill(f: ComponentFixture<GiftOfferingComponent>, v: { amount?: string; name?: string; mobile?: string; email?: string }) {
    const c = f.componentInstance.form.controls;
    c.amount.setValue(v.amount ?? '');
    c.name.setValue(v.name ?? '');
    c.mobile.setValue(v.mobile ?? '');
    c.email.setValue(v.email ?? '');
    f.detectChanges();
  }

  function submit(f: ComponentFixture<GiftOfferingComponent>): TestRequest | null {
    f.componentInstance.give();
    f.detectChanges();
    const reqs = http.match('/api/v1/public/gift-offerings');
    return reqs.length ? reqs[0] : null;
  }

  async function settle(f: ComponentFixture<GiftOfferingComponent>): Promise<void> {
    for (let i = 0; i < 5; i++) {
      await Promise.resolve();
    }
    await f.whenStable();
    f.detectChanges();
  }

  it('sends an anonymous offering with only the amount and an Idempotency-Key', () => {
    const f = create();
    fill(f, { amount: '500' });
    const req = submit(f)!;
    expect(req.request.body).toEqual({ amountPaise: 50000, contributorName: null, contributorMobile: null, contributorEmail: null });
    expect(req.request.headers.get('Idempotency-Key')).toMatch(/^[A-Za-z0-9-]{16,64}$/);
  });

  for (const [label, input, expected] of [
    ['name only', { name: ' Grace ' }, { contributorName: 'Grace', contributorMobile: null, contributorEmail: null }],
    ['email only', { email: 'g@example.com' }, { contributorName: null, contributorMobile: null, contributorEmail: 'g@example.com' }],
    ['mobile only', { mobile: '98765 43210' }, { contributorName: null, contributorMobile: '+919876543210', contributorEmail: null }],
    ['name and email', { name: 'Grace', email: 'g@example.com' }, { contributorName: 'Grace', contributorMobile: null, contributorEmail: 'g@example.com' }],
    ['name and mobile', { name: 'Grace', mobile: '09876543210' }, { contributorName: 'Grace', contributorMobile: '+919876543210', contributorEmail: null }],
    ['name, email and mobile', { name: 'Grace', mobile: '+91 9876543210', email: 'g@example.com' },
      { contributorName: 'Grace', contributorMobile: '+919876543210', contributorEmail: 'g@example.com' }],
  ] as const) {
    it(`accepts optional details: ${label}`, () => {
      const f = create();
      fill(f, { amount: '250.50', ...input });
      const req = submit(f)!;
      expect(req.request.body).toEqual({ amountPaise: 25050, ...expected });
    });
  }

  it('blocks empty, zero, malformed and too-large amounts and invalid contact details before calling the server', () => {
    const f = create();
    for (const amount of ['', '0', '-5', '12.345', 'abc', '10000001']) {
      fill(f, { amount });
      expect(submit(f)).withContext(amount).toBeNull();
      expect(f.componentInstance.amountError()).withContext(amount).not.toBeNull();
    }
    fill(f, { amount: '100', email: 'not-an-email' });
    expect(submit(f)).toBeNull();
    fill(f, { amount: '100', mobile: '12345' });
    expect(submit(f)).toBeNull();
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="give"]')!.textContent).toContain('giftOffering.give');
  });

  it('shows the backend validation error for the amount (e.g. above the configured ceiling)', () => {
    const f = create();
    fill(f, { amount: '5000' });
    submit(f)!.flush({ success: false, error: { code: 'VALIDATION_ERROR', message: 'x', fieldErrors: { amountPaise: 'too large' } } },
      { status: 400, statusText: 'Bad Request' });
    f.detectChanges();
    expect(f.componentInstance.amountError()).toBe('giftOffering.amountError.server');
    expect(f.componentInstance.message()).toBe('errors.VALIDATION_ERROR');
  });

  it('opens Razorpay, verifies with the backend and shows the receipt page', async () => {
    const f = create();
    razorpay.open.and.resolveTo({ kind: 'success', response: { razorpay_order_id: 'order_1', razorpay_payment_id: 'pay_1', razorpay_signature: 'sig' } });
    fill(f, { amount: '500', email: 'g@example.com' });
    submit(f)!.flush({ success: true, data: offering('PENDING') });
    await settle(f);
    expect(razorpay.open).toHaveBeenCalledWith(jasmine.objectContaining({ orderId: 'order_1', amount: 50000, email: 'g@example.com' }));
    const verify = http.expectOne('/api/v1/public/gift-offerings/verify');
    expect(verify.request.body).toEqual({ receiptNumber: 'GIFT27-7K4M9P', accessToken: TOKEN, razorpayOrderId: 'order_1',
      razorpayPaymentId: 'pay_1', razorpaySignature: 'sig' });
    verify.flush({ success: true, data: offering('SUCCESSFUL') });
    await settle(f);
    expect(router.navigate).toHaveBeenCalledWith(['/gift-offering/receipt', 'GIFT27-7K4M9P'],
      jasmine.objectContaining({ fragment: 't=' + TOKEN }));
  });

  it('a cancelled checkout shows "not completed" and paying again reuses the same offering', async () => {
    const f = create();
    razorpay.open.and.resolveTo({ kind: 'dismissed' });
    fill(f, { amount: '500' });
    const first = submit(f)!;
    const key = first.request.headers.get('Idempotency-Key');
    first.flush({ success: true, data: offering('PENDING') });
    await settle(f);
    expect(f.componentInstance.message()).toBe('giftOffering.notCompleted');
    expect(router.navigate).not.toHaveBeenCalled();
    expect(f.componentInstance.busy()).toBeFalse();
    const again = submit(f)!;
    expect(again.request.headers.get('Idempotency-Key')).withContext('same request, same key').toBe(key);
    again.flush({ success: true, data: offering('PENDING') });
    await settle(f);
    fill(f, { amount: '600' });
    expect(submit(f)!.request.headers.get('Idempotency-Key')).withContext('changed amount, new key').not.toBe(key);
  });

  it('never reports failure when the server cannot confirm the payment: the receipt page checks safely', async () => {
    const f = create();
    razorpay.open.and.resolveTo({ kind: 'success', response: { razorpay_order_id: 'order_1', razorpay_payment_id: 'pay_1', razorpay_signature: 'sig' } });
    fill(f, { amount: '500' });
    submit(f)!.flush({ success: true, data: offering('PENDING') });
    await settle(f);
    http.expectOne('/api/v1/public/gift-offerings/verify').flush(
      { success: false, error: { code: 'PAYMENT_PROVIDER_UNAVAILABLE', message: 'x' } }, { status: 502, statusText: 'Bad Gateway' });
    await settle(f);
    expect(router.navigate).toHaveBeenCalledWith(['/gift-offering/receipt', 'GIFT27-7K4M9P'],
      jasmine.objectContaining({ state: { offering: jasmine.objectContaining({ status: 'PENDING' }) } }));
  });
});

describe('V14 gift receipt page', () => {
  let http: HttpTestingController;
  let razorpay: jasmine.SpyObj<RazorpayCheckoutService>;

  function create(fragment: string | null): ComponentFixture<GiftReceiptComponent> {
    razorpay = jasmine.createSpyObj<RazorpayCheckoutService>('RazorpayCheckoutService', ['open']);
    TestBed.configureTestingModule({
      imports: [GiftReceiptComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideRouter([]), provideNoopAnimations(), { provide: RazorpayCheckoutService, useValue: razorpay },
        { provide: ActivatedRoute, useValue: { snapshot: { fragment } } }],
    });
    http = TestBed.inject(HttpTestingController);
    const f = TestBed.createComponent(GiftReceiptComponent);
    f.componentRef.setInput('receipt', 'GIFT27-7K4M9P');
    f.detectChanges();
    http.match('/api/v1/public/camp').forEach((r) => r.flush({ success: true, data: CAMP }));
    return f;
  }

  const text = (f: ComponentFixture<unknown>) => (f.nativeElement as HTMLElement).textContent ?? '';

  it('shows the persisted receipt only after verified success, and can print it', () => {
    const f = create('t=' + TOKEN);
    const req = http.expectOne('/api/v1/public/gift-offerings/status');
    expect(req.request.body).toEqual({ receiptNumber: 'GIFT27-7K4M9P', accessToken: TOKEN, refresh: false });
    req.flush({ success: true, data: offering('SUCCESSFUL') });
    f.detectChanges();
    const receipt = (f.nativeElement as HTMLElement).querySelector('[data-testid="receipt"]')!;
    expect(text(f)).toContain('giftOffering.thanksTitle');
    expect(receipt.textContent).toContain('GIFT27-7K4M9P');
    expect(receipt.textContent).toContain('Grace Paul');
    expect(receipt.textContent).toContain('+919876543210');
    expect(receipt.textContent).toContain('grace@example.com');
    expect(receipt.textContent).toContain('pay_ABC');
    expect(receipt.textContent).toContain('giftOffering.status.SUCCESSFUL');
    expect(receipt.textContent).toContain('giftOffering.verse');
    expect(receipt.textContent).toContain('giftOffering.verseRef');
    const print = spyOn(window, 'print');
    f.componentInstance.print();
    expect(print).toHaveBeenCalled();
  });

  it('omits contributor details that were not given', () => {
    const f = create('t=' + TOKEN);
    const anon = offering('SUCCESSFUL');
    anon.receipt = { ...anon.receipt!, contributorName: null, contributorMobile: null, contributorEmail: null };
    http.expectOne('/api/v1/public/gift-offerings/status').flush({ success: true, data: anon });
    f.detectChanges();
    expect(text(f)).not.toContain('giftOffering.name');
    expect(text(f)).not.toContain('giftOffering.emailSent');
  });

  it('pending: no receipt, and "check status" asks the backend to check with Razorpay', () => {
    const f = create('t=' + TOKEN);
    http.expectOne('/api/v1/public/gift-offerings/status').flush({ success: true, data: offering('PENDING') });
    f.detectChanges();
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="receipt"]')).toBeNull();
    expect(text(f)).toContain('giftOffering.statusText.PENDING');
    ((f.nativeElement as HTMLElement).querySelector('[data-testid="check"]') as HTMLButtonElement).click();
    const check = http.expectOne('/api/v1/public/gift-offerings/status');
    expect(check.request.body.refresh).toBeTrue();
    check.flush({ success: true, data: offering('SUCCESSFUL') });
    f.detectChanges();
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="receipt"]')).not.toBeNull();
  });

  it('failed: offers to pay again on the same order and shows the backend result', async () => {
    const f = create('t=' + TOKEN);
    http.expectOne('/api/v1/public/gift-offerings/status').flush({ success: true, data: offering('FAILED') });
    f.detectChanges();
    expect(text(f)).toContain('giftOffering.statusText.FAILED');
    razorpay.open.and.resolveTo({ kind: 'success', response: { razorpay_order_id: 'order_1', razorpay_payment_id: 'pay_2', razorpay_signature: 's' } });
    const paying = f.componentInstance.pay(f.componentInstance.offering()!);
    for (let i = 0; i < 5; i++) {
      await Promise.resolve();
    }
    http.expectOne('/api/v1/public/gift-offerings/verify').flush({ success: true, data: offering('SUCCESSFUL') });
    await paying;
    f.detectChanges();
    expect(razorpay.open).toHaveBeenCalledWith(jasmine.objectContaining({ orderId: 'order_1' }));
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="receipt"]')).not.toBeNull();
  });

  it('refunded: no receipt and no payment button', () => {
    const f = create('t=' + TOKEN);
    http.expectOne('/api/v1/public/gift-offerings/status').flush({ success: true, data: offering('REFUNDED') });
    f.detectChanges();
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="receipt"]')).toBeNull();
    expect((f.nativeElement as HTMLElement).querySelector('[data-testid="retry"]')).toBeNull();
    expect(text(f)).toContain('giftOffering.statusText.REFUNDED');
  });

  it('a wrong or missing link shows "not found" without revealing anything', () => {
    const f = create('t=' + TOKEN);
    http.expectOne('/api/v1/public/gift-offerings/status').flush(
      { success: false, error: { code: 'NOT_FOUND', message: 'x' } }, { status: 404, statusText: 'Not Found' });
    f.detectChanges();
    expect(text(f)).toContain('giftOffering.notFoundTitle');

    TestBed.resetTestingModule();
    const g = create(null);
    http.expectNone('/api/v1/public/gift-offerings/status');
    expect(text(g)).toContain('giftOffering.notFoundTitle');
  });

  it('uses the same key for the same request across retries (GiftOfferingService)', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    sessionStorage.clear();
    const s = TestBed.inject(GiftOfferingService);
    const a = s.idempotencyKeyFor({ amountPaise: 100 });
    expect(s.idempotencyKeyFor({ amountPaise: 100 })).toBe(a);
    expect(s.idempotencyKeyFor({ amountPaise: 200 })).not.toBe(a);
    s.forgetKey();
    expect(s.idempotencyKeyFor({ amountPaise: 200 })).not.toBe(a);
  });
});
