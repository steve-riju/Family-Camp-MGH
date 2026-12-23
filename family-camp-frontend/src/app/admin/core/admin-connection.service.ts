import { Injectable, signal } from '@angular/core';

/**
 * Admin-side connection state. Set when the server cannot be reached (network, timeout or 502/503/504) and
 * cleared by the next successful response. Never treated as "signed out".
 */
@Injectable({ providedIn: 'root' })
export class AdminConnectionService {
  private readonly _down = signal(false);
  readonly down = this._down.asReadonly();

  markDown(): void {
    this._down.set(true);
  }

  markUp(): void {
    if (this._down()) {
      this._down.set(false);
    }
  }
}
