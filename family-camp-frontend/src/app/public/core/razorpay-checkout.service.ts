import { DOCUMENT } from '@angular/common';
import { Injectable, NgZone, inject } from '@angular/core';

/** Razorpay Checkout handler response (docs/08 §3 step 6). Only a signal to verify — never proof of payment. */
export interface RazorpaySuccess {
  razorpay_payment_id: string;
  razorpay_order_id: string;
  razorpay_signature: string;
}

export type CheckoutOutcome =
  | { kind: 'success'; response: RazorpaySuccess }
  | { kind: 'dismissed' }
  /** The accommodation hold ended while the window was open, so the window was closed (QA D-01). */
  | { kind: 'expired' };

export interface CheckoutOptions {
  keyId: string;
  orderId: string;
  amount: number;
  name: string;
  description: string;
  mobile: string | null;
  email: string | null;
  /** End of the accommodation hold (ISO instant), if the booking has one: the window closes then (QA D-01). */
  holdExpiresAt?: string | null;
  /**
   * Called if Razorpay still reports a successful payment after the window was closed for hold expiry
   * (a payment already in progress at that moment). It must be verified like any other payment, never dropped.
   */
  onLateSuccess?: (response: RazorpaySuccess) => void;
}

interface RazorpayInstance {
  open(): void;
  close(): void;
  on(event: string, handler: (response: unknown) => void): void;
}

declare global {
  interface Window {
    Razorpay?: new (options: Record<string, unknown>) => RazorpayInstance;
  }
}

const SCRIPT_URL = 'https://checkout.razorpay.com/v1/checkout.js';

/** Loads Razorpay's hosted checkout script on demand and opens the payment window. */
@Injectable({ providedIn: 'root' })
export class RazorpayCheckoutService {
  private readonly document = inject(DOCUMENT);
  private readonly zone = inject(NgZone);
  private loading: Promise<void> | null = null;

  load(): Promise<void> {
    if (this.document.defaultView?.Razorpay) {
      return Promise.resolve();
    }
    if (!this.loading) {
      this.loading = new Promise<void>((resolve, reject) => {
        const script = this.document.createElement('script');
        script.src = SCRIPT_URL;
        script.async = true;
        script.onload = () => resolve();
        script.onerror = () => {
          this.loading = null;
          script.remove();
          reject(new Error('Razorpay checkout could not be loaded'));
        };
        this.document.body.appendChild(script);
      });
    }
    return this.loading;
  }

  async open(options: CheckoutOptions): Promise<CheckoutOutcome> {
    await this.load();
    const Razorpay = this.document.defaultView?.Razorpay;
    if (!Razorpay) {
      throw new Error('Razorpay checkout unavailable');
    }
    const holdMs = options.holdExpiresAt ? Date.parse(options.holdExpiresAt) - Date.now() : null;
    if (holdMs !== null && holdMs <= 0) {
      return { kind: 'expired' };
    }
    return new Promise<CheckoutOutcome>((resolve) => {
      let settled = false;
      let expiryTimer: ReturnType<typeof setTimeout> | null = null;
      const settle = (outcome: CheckoutOutcome) => {
        if (expiryTimer) {
          clearTimeout(expiryTimer);
        }
        if (!settled) {
          settled = true;
          resolve(outcome);
        } else if (outcome.kind === 'success') {
          options.onLateSuccess?.(outcome.response);
        }
      };
      const rzp = new Razorpay({
        key: options.keyId,
        order_id: options.orderId,
        amount: options.amount,
        currency: 'INR',
        name: options.name,
        description: options.description,
        prefill: { contact: options.mobile ?? undefined, email: options.email ?? undefined },
        handler: (response: RazorpaySuccess) => this.zone.run(() => settle({ kind: 'success', response })),
        modal: { ondismiss: () => this.zone.run(() => settle({ kind: 'dismissed' })), confirm_close: true },
        // Razorpay's own limit (whole seconds) so the window stops accepting payment when the hold ends.
        ...(holdMs !== null ? { timeout: Math.max(1, Math.floor(holdMs / 1000)) } : {}),
      });
      if (holdMs !== null) {
        // Backstop: close the window ourselves at hold expiry. The backend still handles a payment that completes
        // after this (late payment: re-reserve if available, otherwise admin review; docs/08, D10).
        expiryTimer = setTimeout(() => this.zone.run(() => {
          settle({ kind: 'expired' });
          try {
            rzp.close();
          } catch {
            // already closed
          }
        }), holdMs);
      }
      // A failed attempt stays inside the Razorpay window (the user can try another method);
      // the backend learns of failures through verification, webhook and reconciliation.
      rzp.open();
    });
  }
}
