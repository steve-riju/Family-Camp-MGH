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
  | { kind: 'dismissed' };

export interface CheckoutOptions {
  keyId: string;
  orderId: string;
  amount: number;
  name: string;
  description: string;
  mobile: string | null;
  email: string | null;
}

interface RazorpayInstance {
  open(): void;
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
    return new Promise<CheckoutOutcome>((resolve) => {
      const rzp = new Razorpay({
        key: options.keyId,
        order_id: options.orderId,
        amount: options.amount,
        currency: 'INR',
        name: options.name,
        description: options.description,
        prefill: { contact: options.mobile ?? undefined, email: options.email ?? undefined },
        handler: (response: RazorpaySuccess) => this.zone.run(() => resolve({ kind: 'success', response })),
        modal: { ondismiss: () => this.zone.run(() => resolve({ kind: 'dismissed' })), confirm_close: true },
      });
      // A failed attempt stays inside the Razorpay window (the user can try another method);
      // the backend learns of failures through verification, webhook and reconciliation.
      rzp.open();
    });
  }
}
