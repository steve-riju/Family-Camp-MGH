import { Injectable, signal } from '@angular/core';
import { Observable, Subject } from 'rxjs';

/**
 * Browser-reported connectivity for the whole app (public site and admin portal).
 * "Offline" is reliable (no network at all); "online" only means a network exists: the server may still be
 * unreachable, which requests report on their own (NETWORK_ERROR / SERVICE_UNAVAILABLE).
 */
@Injectable({ providedIn: 'root' })
export class NetworkStatusService {
  private readonly _online = signal(isOnline());
  readonly online = this._online.asReadonly();

  private readonly reconnected = new Subject<void>();
  /** Fires when the browser comes back online; pages may reload data (never resubmit a form). */
  readonly reconnected$: Observable<void> = this.reconnected.asObservable();

  constructor() {
    if (typeof window === 'undefined') {
      return;
    }
    window.addEventListener('online', () => {
      this._online.set(true);
      this.reconnected.next();
    });
    window.addEventListener('offline', () => this._online.set(false));
  }
}

export function isOnline(): boolean {
  return typeof navigator === 'undefined' || navigator.onLine !== false;
}
