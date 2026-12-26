import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, flushMicrotasks } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { BookingDraftService } from '../core/booking-draft.service';
import { RazorpayCheckoutService } from '../core/razorpay-checkout.service';
import { PaymentComponent } from './payment.component';

const REF = 'FC27-ABC123';
const CHECKOUT = {
  bookingReference: REF, amount: 60000, bookingStatus: 'PENDING_PAYMENT', paymentStatus: 'PENDING',
  inventoryHoldExpiresAt: null, razorpay: { keyId: 'rzp_test_x', orderId: 'order_1' },
} as never;
const VERIFY = { bookingReference: REF, razorpayOrderId: 'order_1', razorpayPaymentId: 'pay_1', razorpaySignature: 'sig' };

describe('PaymentComponent – never offer a second payment while one is unconfirmed', () => {
  let razorpay: jasmine.SpyObj<RazorpayCheckoutService>;

  function setup(prepare: (draft: BookingDraftService) => void = () => undefined) {
    sessionStorage.clear();
    razorpay = jasmine.createSpyObj<RazorpayCheckoutService>('RazorpayCheckoutService', ['open']);
    TestBed.configureTestingModule({
      imports: [PaymentComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideNoopAnimations(), provideRouter([]), { provide: RazorpayCheckoutService, useValue: razorpay }],
    });
    const draft = TestBed.inject(BookingDraftService);
    draft.setCheckout(CHECKOUT);
    prepare(draft);
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    const fixture = TestBed.createComponent(PaymentComponent);
    fixture.componentRef.setInput('reference', REF);
    fixture.detectChanges();
    return { fixture, draft, router, el: fixture.nativeElement as HTMLElement, http: TestBed.inject(HttpTestingController) };
  }

  const button = (el: HTMLElement, text: string) =>
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes(text)) as HTMLButtonElement | undefined;

  afterEach(() => sessionStorage.clear());

  it('offers Pay for a fresh checkout', () => {
    const { el } = setup();
    expect(button(el, 'payment.payNow')).toBeDefined();
    expect(el.textContent).not.toContain('state.paySubmittedTitle');
  });

  it('after a refresh mid-verification: no Pay button, "do not pay again", and a way to check the status', () => {
    const { el } = setup((d) => d.markPaymentSubmitted(REF));
    expect(button(el, 'payment.payNow')).toBeUndefined();
    expect(button(el, 'payment.checkAgain')).toBeUndefined();
    expect(el.textContent).toContain('state.paySubmittedTitle');
    expect(el.textContent).toContain('state.paySubmittedText');
    expect(el.querySelector('a[href="/booking/lookup"]')).not.toBeNull();
  });

  it('re-checks the same payment once, even on a double tap', () => {
    const { el, http, router } = setup((d) => {
      d.markPaymentSubmitted(REF);
      d.lastVerify.set(VERIFY);
    });
    const check = button(el, 'state.checkStatus')!;
    check.click();
    check.click();
    const req = http.expectOne('/api/v1/public/payments/razorpay/verify');
    expect(req.request.body).toEqual(VERIFY);
    req.flush({ success: true, data: { bookingReference: REF, bookingStatus: 'CONFIRMED', paymentStatus: 'CAPTURED', result: 'CONFIRMED' } });
    expect(router.navigate).toHaveBeenCalledWith(['/booking/confirmation', REF]);
  });

  it('a double tap on Pay opens Razorpay once; the guard is set before verification starts', fakeAsync(() => {
    const { fixture, el, draft, http } = setup();
    razorpay.open.and.resolveTo({ kind: 'success', response: {
      razorpay_order_id: 'order_1', razorpay_payment_id: 'pay_1', razorpay_signature: 'sig' } } as never);
    const pay = button(el, 'payment.payNow')!;
    pay.click();
    pay.click();
    flushMicrotasks();
    expect(razorpay.open).toHaveBeenCalledTimes(1);
    expect(draft.paymentSubmittedFor()).toBe(REF);
    // Verification cannot reach the server: the result stays "pending" and the guard stays on.
    http.expectOne('/api/v1/public/payments/razorpay/verify').error(new ProgressEvent('error'), { status: 0 });
    expect(draft.paymentSubmittedFor()).toBe(REF);
    expect(draft.verification()?.result).toBe('PAYMENT_PENDING');
    fixture.destroy(); // stops the hold countdown timer
  }));
});

describe('BookingDraftService – payment submitted guard', () => {
  beforeEach(() => sessionStorage.clear());
  afterEach(() => sessionStorage.clear());

  it('survives a page refresh and stores only the booking reference', () => {
    new BookingDraftService().markPaymentSubmitted(REF);
    expect(new BookingDraftService().paymentSubmittedFor()).toBe(REF);
    const stored = sessionStorage.getItem('fc.booking') ?? '';
    expect(stored).not.toContain('pay_');
    expect(stored).not.toContain('sig');
  });

  it('is cleared by a decided result, kept while the result is still pending', () => {
    const draft = new BookingDraftService();
    draft.markPaymentSubmitted(REF);
    draft.setVerification({ bookingReference: REF, bookingStatus: 'PENDING_PAYMENT', paymentStatus: 'PENDING', result: 'PAYMENT_PENDING' } as never);
    expect(draft.paymentSubmittedFor()).toBe(REF);
    draft.setVerification({ bookingReference: REF, bookingStatus: 'CONFIRMED', paymentStatus: 'CAPTURED', result: 'CONFIRMED' } as never);
    expect(draft.paymentSubmittedFor()).toBeNull();
  });
});
