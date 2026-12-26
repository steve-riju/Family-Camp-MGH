import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { ApiError } from '../../core/api/api-response';
import { PublicApiService } from './public-api.service';
import { parseGiftRupees } from './public-format';
import { GiftOffering, GiftOfferingRequest } from './public.models';
import { RazorpayCheckoutService } from './razorpay-checkout.service';

/** Razorpay's minimum (₹1). The backend enforces the same rule and the configured maximum. */
export const OFFERING_MIN_PAISE = 100;

export type OfferingParse = { paise: number } | { error: 'required' | 'invalid' | 'tooSmall' | 'tooLarge' };

/** Required offering amount in rupees → paise (string maths; UX only, the backend re-validates). */
export function parseOfferingRupees(text: string | null | undefined): OfferingParse {
  const parsed = parseGiftRupees(text);
  if ('error' in parsed) {
    return parsed;
  }
  if (parsed.paise === 0) {
    return (text ?? '').trim() === '' ? { error: 'required' } : { error: 'tooSmall' };
  }
  return parsed.paise < OFFERING_MIN_PAISE ? { error: 'tooSmall' } : parsed;
}

/** Receipt link: the secret token goes in the URL fragment, which browsers never send to any server. */
export function receiptRoute(o: Pick<GiftOffering, 'receiptNumber' | 'accessToken'>): { commands: string[]; fragment: string } {
  return { commands: ['/gift-offering/receipt', o.receiptNumber], fragment: 't=' + o.accessToken };
}

export type GiftPayOutcome =
  /** The backend answered after verifying with Razorpay (may still be pending). */
  | { kind: 'answered'; offering: GiftOffering }
  | { kind: 'dismissed' }
  /** Razorpay reported a payment but our server could not confirm it yet: never call it failed. */
  | { kind: 'unconfirmed' }
  | { kind: 'rejected'; error: ApiError }
  | { kind: 'checkoutUnavailable' };

const KEY_STORE = 'mgh.giftOffering.key';

/**
 * Standalone gift offering checkout (V14), separate from booking checkout. The Razorpay callback is only a signal:
 * the result shown always comes from the backend.
 */
@Injectable({ providedIn: 'root' })
export class GiftOfferingService {
  private readonly api = inject(PublicApiService);
  private readonly razorpay = inject(RazorpayCheckoutService);

  /** Same request → same Idempotency-Key (a retry never creates a second offering); changed request → new key. */
  idempotencyKeyFor(req: GiftOfferingRequest): string {
    const body = JSON.stringify(req);
    try {
      const saved = JSON.parse(sessionStorage.getItem(KEY_STORE) ?? 'null') as { key: string; body: string } | null;
      if (saved?.body === body) {
        return saved.key;
      }
    } catch {
      // storage unavailable: a fresh key is still correct
    }
    const key = newKey();
    try {
      sessionStorage.setItem(KEY_STORE, JSON.stringify({ key, body }));
    } catch {
      // ignore
    }
    return key;
  }

  /** After success the next offering must get a new key. */
  forgetKey(): void {
    try {
      sessionStorage.removeItem(KEY_STORE);
    } catch {
      // ignore
    }
  }

  async pay(o: GiftOffering, eventName: string, description: string, prefill: { mobile: string | null; email: string | null }): Promise<GiftPayOutcome> {
    if (!o.razorpay) {
      return { kind: 'answered', offering: o };
    }
    let outcome;
    try {
      outcome = await this.razorpay.open({
        keyId: o.razorpay.keyId,
        orderId: o.razorpay.orderId,
        amount: o.amountPaise,
        name: eventName,
        description,
        mobile: prefill.mobile,
        email: prefill.email,
      });
    } catch {
      return { kind: 'checkoutUnavailable' };
    }
    if (outcome.kind !== 'success') {
      return { kind: 'dismissed' };
    }
    try {
      const verified = await firstValueFrom(this.api.verifyGiftOffering({
        receiptNumber: o.receiptNumber,
        accessToken: o.accessToken,
        razorpayOrderId: outcome.response.razorpay_order_id,
        razorpayPaymentId: outcome.response.razorpay_payment_id,
        razorpaySignature: outcome.response.razorpay_signature,
      }));
      return { kind: 'answered', offering: verified };
    } catch (e: unknown) {
      if (isConnectionError(e) || (e instanceof ApiError && e.code === 'PAYMENT_PROVIDER_UNAVAILABLE')) {
        return { kind: 'unconfirmed' };
      }
      return e instanceof ApiError ? { kind: 'rejected', error: e } : { kind: 'unconfirmed' };
    }
  }
}

function newKey(): string {
  const c: Crypto = globalThis.crypto;
  if (typeof c.randomUUID === 'function') {
    return c.randomUUID();
  }
  const bytes = new Uint8Array(16);
  c.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}
