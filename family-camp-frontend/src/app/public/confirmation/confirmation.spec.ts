import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { BookingDraftService } from '../core/booking-draft.service';
import { ConfirmationComponent } from './confirmation.component';

describe('ConfirmationComponent – payment verification pending', () => {
  const verify = { bookingReference: 'FC27-ABC123', razorpayOrderId: 'order_1', razorpayPaymentId: 'pay_1', razorpaySignature: 'sig' };

  function setup() {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [ConfirmationComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideNoopAnimations(), provideRouter([])],
    });
    const draft = TestBed.inject(BookingDraftService);
    draft.setVerification({ bookingReference: 'FC27-ABC123', bookingStatus: 'PENDING_PAYMENT', paymentStatus: 'PENDING', result: 'PAYMENT_PENDING' } as never);
    draft.lastVerify.set(verify);
    draft.verifyInterrupted.set(true);
    const fixture = TestBed.createComponent(ConfirmationComponent);
    fixture.componentRef.setInput('reference', 'FC27-ABC123');
    fixture.detectChanges();
    return { fixture, draft, http: TestBed.inject(HttpTestingController) };
  }

  afterEach(() => sessionStorage.clear());

  it('explains the interrupted connection and re-checks the same payment (no new payment)', () => {
    const { fixture, http } = setup();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('result.connectionLost');
    expect(el.textContent).not.toContain('result.tryAgain');
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('result.checkAgain')) as HTMLButtonElement).click();
    const req = http.expectOne('/api/v1/public/payments/razorpay/verify');
    expect(req.request.body).toEqual(verify);
    req.flush({ success: true, data: { bookingReference: 'FC27-ABC123', bookingStatus: 'CONFIRMED', paymentStatus: 'CAPTURED', result: 'CONFIRMED' } });
    fixture.detectChanges();
    expect(el.textContent).toContain('result.title.CONFIRMED');
    expect(el.textContent).not.toContain('result.connectionLost');
  });

  it('stays pending (never "failed") when the server is still unreachable', () => {
    const { fixture, http } = setup();
    const el: HTMLElement = fixture.nativeElement;
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('result.checkAgain')) as HTMLButtonElement).click();
    http.expectOne('/api/v1/public/payments/razorpay/verify').error(new ProgressEvent('error'), { status: 0 });
    fixture.detectChanges();
    expect(el.textContent).toContain('result.title.PAYMENT_PENDING');
    expect(el.textContent).toContain('result.stillUnreachable');
    expect(el.textContent).not.toContain('result.title.PAYMENT_FAILED');
  });
});
