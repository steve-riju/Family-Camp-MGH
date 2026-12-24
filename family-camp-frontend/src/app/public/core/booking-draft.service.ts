import { Injectable, computed, signal } from '@angular/core';

import { BookingRequest, Checkout, Quote, Verification, VerifyRequest } from './public.models';

interface DraftState {
  request: BookingRequest | null;
  quote: Quote | null;
  /** Reused while the request body is unchanged, so a retried submit cannot create a second booking. */
  idempotencyKey: string | null;
  keyBody: string | null;
  checkout: Checkout | null;
  verification: Verification | null;
  /**
   * Booking reference whose Razorpay checkout reported a payment that the backend has not decided yet. Survives a
   * refresh so the payment page never offers "Pay" again while that payment's outcome is unknown. Only the
   * reference is stored, never payment ids or signatures.
   */
  paymentSubmittedFor: string | null;
}

const STORAGE_KEY = 'fc.booking';
const EMPTY: DraftState = { request: null, quote: null, idempotencyKey: null, keyBody: null, checkout: null, verification: null, paymentSubmittedFor: null };

/**
 * The in-progress public booking, kept for this browser tab only (sessionStorage) so a refresh does not
 * lose the form. Cleared after the result page is left. Nothing here is authoritative: totals come from
 * the backend quote and the booking state from the backend.
 */
@Injectable({ providedIn: 'root' })
export class BookingDraftService {
  private readonly state = signal<DraftState>(this.load());

  readonly request = computed(() => this.state().request);
  readonly quote = computed(() => this.state().quote);
  readonly checkout = computed(() => this.state().checkout);
  readonly verification = computed(() => this.state().verification);
  readonly paymentSubmittedFor = computed(() => this.state().paymentSubmittedFor);

  setRequest(request: BookingRequest): void {
    this.patch({ request, quote: null });
  }

  setQuote(quote: Quote): void {
    this.patch({ quote });
  }

  setCheckout(checkout: Checkout): void {
    this.patch({ checkout });
  }

  /** A decided result (confirmed, under review or failed) ends the "payment submitted" guard; pending keeps it. */
  setVerification(verification: Verification): void {
    const decided = verification.result !== 'PAYMENT_PENDING';
    this.patch(decided && this.state().paymentSubmittedFor === verification.bookingReference
      ? { verification, paymentSubmittedFor: null }
      : { verification });
  }

  markPaymentSubmitted(reference: string): void {
    this.patch({ paymentSubmittedFor: reference });
  }

  /**
   * The Razorpay callback values of the last payment in this tab, kept in memory only (never storage), so the
   * confirmation page can ask the backend again after a connection failure. Re-verifying is idempotent per
   * payment id on the server and never creates a new payment.
   */
  readonly lastVerify = signal<VerifyRequest | null>(null);
  /** The last verification attempt could not reach the server (shown as "we could not confirm yet"). */
  readonly verifyInterrupted = signal(false);

  /** Same body → same key; changed body → new key. */
  idempotencyKeyFor(body: BookingRequest): string {
    const serialized = JSON.stringify(body);
    const s = this.state();
    if (s.idempotencyKey && s.keyBody === serialized) {
      return s.idempotencyKey;
    }
    const key = newKey();
    this.patch({ idempotencyKey: key, keyBody: serialized });
    return key;
  }

  /** Start a new booking but keep the contact and participants for editing. */
  resetPayment(): void {
    this.patch({ checkout: null, verification: null, idempotencyKey: null, keyBody: null, paymentSubmittedFor: null });
  }

  clear(): void {
    this.state.set(EMPTY);
    try {
      sessionStorage.removeItem(STORAGE_KEY);
    } catch {
      // ignore
    }
  }

  private patch(change: Partial<DraftState>): void {
    this.state.update((s) => ({ ...s, ...change }));
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify(this.state()));
    } catch {
      // storage unavailable: the draft still works for this page view
    }
  }

  private load(): DraftState {
    try {
      const raw = sessionStorage.getItem(STORAGE_KEY);
      return raw ? { ...EMPTY, ...(JSON.parse(raw) as DraftState) } : EMPTY;
    } catch {
      return EMPTY;
    }
  }
}

function newKey(): string {
  const c: Crypto = globalThis.crypto;
  if (typeof c.randomUUID === 'function') {
    return c.randomUUID(); // secure contexts (https, localhost)
  }
  const bytes = new Uint8Array(16);
  c.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}
