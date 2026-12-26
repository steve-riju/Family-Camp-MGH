import { TestBed, fakeAsync, flushMicrotasks, tick } from '@angular/core/testing';

import { CheckoutOutcome, RazorpayCheckoutService, RazorpaySuccess } from './razorpay-checkout.service';

/** QA D-01: the Razorpay window must not stay payable after the accommodation hold ends. */
describe('RazorpayCheckoutService – hold expiry', () => {
  let created: { options: Record<string, unknown>; close: jasmine.Spy; open: jasmine.Spy }[];
  const PAID: RazorpaySuccess = { razorpay_order_id: 'order_1', razorpay_payment_id: 'pay_1', razorpay_signature: 'sig' };

  beforeEach(() => {
    created = [];
    window.Razorpay = function FakeRazorpay(this: unknown, options: Record<string, unknown>) {
      const instance = { options, open: jasmine.createSpy('open'), close: jasmine.createSpy('close'), on: () => undefined };
      created.push(instance);
      return instance;
    } as never;
  });
  afterEach(() => delete window.Razorpay);

  const base = { keyId: 'rzp_test_x', orderId: 'order_1', amount: 50000, name: 'Camp', description: 'FC27-ABC123', mobile: null, email: null };

  it('passes a matching Razorpay timeout and closes the window when the hold ends', fakeAsync(() => {
    let outcome: CheckoutOutcome | undefined;
    const expires = new Date(Date.now() + 90_000).toISOString();
    TestBed.inject(RazorpayCheckoutService).open({ ...base, holdExpiresAt: expires }).then((o) => (outcome = o));
    flushMicrotasks();
    const rzp = created[0];
    expect(rzp.open).toHaveBeenCalled();
    expect(rzp.options['timeout']).toBeGreaterThanOrEqual(89);
    expect(rzp.options['timeout']).toBeLessThanOrEqual(90);
    tick(89_000);
    flushMicrotasks();
    expect(outcome).toBeUndefined();
    tick(1_000);
    flushMicrotasks();
    expect(outcome).toEqual({ kind: 'expired' });
    expect(rzp.close).toHaveBeenCalled();
  }));

  it('a payment Razorpay completes after the window was closed is still handed over for verification', fakeAsync(() => {
    const late = jasmine.createSpy('onLateSuccess');
    TestBed.inject(RazorpayCheckoutService)
      .open({ ...base, holdExpiresAt: new Date(Date.now() + 5_000).toISOString(), onLateSuccess: late });
    flushMicrotasks();
    tick(5_000);
    (created[0].options['handler'] as (r: RazorpaySuccess) => void)(PAID);
    expect(late).toHaveBeenCalledWith(PAID);
  }));

  it('a payment before expiry resolves normally and stops the expiry timer', fakeAsync(() => {
    let outcome: CheckoutOutcome | undefined;
    TestBed.inject(RazorpayCheckoutService)
      .open({ ...base, holdExpiresAt: new Date(Date.now() + 60_000).toISOString() }).then((o) => (outcome = o));
    flushMicrotasks();
    (created[0].options['handler'] as (r: RazorpaySuccess) => void)(PAID);
    flushMicrotasks();
    expect(outcome).toEqual({ kind: 'success', response: PAID });
    tick(60_000);
    expect(created[0].close).not.toHaveBeenCalled();
  }));

  it('does not open at all once the hold has already ended', async () => {
    const outcome = await TestBed.inject(RazorpayCheckoutService)
      .open({ ...base, holdExpiresAt: new Date(Date.now() - 1_000).toISOString() });
    expect(outcome).toEqual({ kind: 'expired' });
    expect(created.length).toBe(0);
  });

  it('a booking without accommodation has no hold, so no timeout (docs/08: the hold is not a payment timeout)', fakeAsync(() => {
    TestBed.inject(RazorpayCheckoutService).open({ ...base, holdExpiresAt: null });
    flushMicrotasks();
    expect('timeout' in created[0].options).toBeFalse();
    tick(600_000);
    expect(created[0].close).not.toHaveBeenCalled();
  }));
});
