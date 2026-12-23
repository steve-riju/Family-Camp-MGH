import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { SessionInfo } from './admin.models';
import { adminAuthGuard } from './admin-auth.guard';
import { AdminAuthService } from './admin-auth.service';
import { SessionTimeoutService } from './session-timeout.service';

describe('adminAuthGuard', () => {
  const info = (state: 'ACTIVE' | 'IDLE_WARNING'): SessionInfo => ({
    admin: { id: 1, username: 'a', displayName: 'A', usingInitialPassword: false },
    state,
    warningAt: '2026-12-23T10:15:00Z',
    expiresAt: '2026-12-23T10:17:00Z',
    serverTime: '2026-12-23T10:00:00Z',
    idleTimeoutSeconds: 900,
    graceSeconds: 120,
  });
  let session: jasmine.SpyObj<SessionTimeoutService>;

  function run(sessionResult: Observable<SessionInfo>, authenticated = false, extended = true): unknown {
    session = jasmine.createSpyObj<SessionTimeoutService>('SessionTimeoutService', ['sync', 'warn']);
    session.warn.and.returnValue(of(extended));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SessionTimeoutService, useValue: session },
        {
          provide: AdminAuthService,
          useValue: { isAuthenticated: () => authenticated, session: () => sessionResult, clear: () => undefined },
        },
      ],
    });
    let outcome: unknown;
    TestBed.runInInjectionContext(() => {
      const result = adminAuthGuard({} as ActivatedRouteSnapshot, { url: '/admin/pricing' } as RouterStateSnapshot);
      (result as Observable<unknown>).subscribe((v) => (outcome = v));
    });
    return outcome;
  }

  const url = (outcome: unknown) => TestBed.inject(Router).serializeUrl(outcome as UrlTree);

  it('allows an existing session', () => {
    expect(run(of(info('ACTIVE')), true)).toBeTrue();
  });

  it('restores a valid session on reload and adopts the server window', () => {
    expect(run(of(info('ACTIVE')))).toBeTrue();
    expect(session.sync).toHaveBeenCalled();
    expect(session.warn).not.toHaveBeenCalled();
  });

  it('shows the expiry warning first when reloaded during the warning period', () => {
    expect(run(of(info('IDLE_WARNING')))).toBeTrue();
    expect(session.warn).toHaveBeenCalled();
    TestBed.resetTestingModule();
    expect(run(of(info('IDLE_WARNING')), false, false)).toBeFalse();
  });

  it('sends a signed-out visitor to login with the return URL', () => {
    const err = new ApiError('ADMIN_UNAUTHENTICATED', 'x', 401);
    expect(url(run(throwError(() => err)))).toBe('/admin/login?returnUrl=%2Fadmin%2Fpricing');
  });

  it('explains an expired or revoked session on the login page', () => {
    expect(url(run(throwError(() => new ApiError('ADMIN_SESSION_EXPIRED', 'x', 401))))).toContain('reason=expired');
    TestBed.resetTestingModule();
    expect(url(run(throwError(() => new ApiError('ADMIN_SESSION_REVOKED', 'x', 401))))).toContain('reason=revoked');
  });

  it('does not mistake an unreachable server for a signed-out session', () => {
    const err = new ApiError('NETWORK_ERROR', 'x', 0);
    expect(url(run(throwError(() => err)))).toBe('/admin/unavailable?returnUrl=%2Fadmin%2Fpricing');
  });
});
