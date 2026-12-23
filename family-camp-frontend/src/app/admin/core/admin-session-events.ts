import { Injectable } from '@angular/core';
import { Subject } from 'rxjs';

/** Why the admin is back on the login page (login shows a matching message). */
export type SessionEndReason = 'expired' | 'idle' | 'revoked' | 'ended' | 'signed-out';

/**
 * Dependency-free bridge from the root HTTP interceptor (initial bundle) to SessionTimeoutService (lazy admin
 * chunk), so the dialog and session code never load for public visitors.
 */
@Injectable({ providedIn: 'root' })
export class AdminSessionEvents {
  readonly activity$ = new Subject<void>();
  readonly idle$ = new Subject<void>();
  readonly ended$ = new Subject<SessionEndReason>();
}

export function reasonFor(code: string): SessionEndReason {
  return code === 'ADMIN_SESSION_REVOKED' ? 'revoked' : 'expired';
}
