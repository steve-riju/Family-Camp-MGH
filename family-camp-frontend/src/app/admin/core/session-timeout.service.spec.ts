import { DestroyRef } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Subject, of } from 'rxjs';

import { SessionInfo } from './admin.models';
import { AdminAuthService } from './admin-auth.service';
import { AdminSessionEvents } from './admin-session-events';
import { SessionTimeoutService } from './session-timeout.service';
import { SessionWarningResult } from './session-warning-dialog.component';

describe('SessionTimeoutService', () => {
  const MIN = 60_000;
  let service: SessionTimeoutService;
  let dialog: { open: jasmine.Spy; closeAll: jasmine.Spy };
  let closed: Subject<SessionWarningResult | undefined>;
  let router: { url: string; navigate: jasmine.Spy };
  let auth: { logout: jasmine.Spy; clear: jasmine.Spy; session: jasmine.Spy };
  let destroy: () => void;

  const info = (now: number, idleFor = 0): SessionInfo => ({
    admin: { id: 1, username: 'a', displayName: 'A', usingInitialPassword: false },
    state: idleFor >= 15 * MIN ? 'IDLE_WARNING' : 'ACTIVE',
    warningAt: new Date(now - idleFor + 15 * MIN).toISOString(),
    expiresAt: new Date(now - idleFor + 17 * MIN).toISOString(),
    serverTime: new Date(now).toISOString(),
    idleTimeoutSeconds: 900,
    graceSeconds: 120,
  });

  beforeEach(() => {
    localStorage.clear();
    jasmine.clock().install();
    jasmine.clock().mockDate(new Date('2026-12-23T10:00:00Z'));
    closed = new Subject();
    const ref = { afterClosed: () => closed.asObservable(), close: jasmine.createSpy('close').and.callFake((r?: SessionWarningResult) => closed.next(r)) };
    dialog = { open: jasmine.createSpy('open').and.returnValue(ref), closeAll: jasmine.createSpy('closeAll') };
    router = { url: '/admin/bookings', navigate: jasmine.createSpy('navigate').and.resolveTo(true) };
    auth = { logout: jasmine.createSpy('logout').and.returnValue(of(undefined)), clear: jasmine.createSpy('clear'), session: jasmine.createSpy('session') };
    TestBed.configureTestingModule({
      providers: [
        { provide: MatDialog, useValue: dialog },
        { provide: Router, useValue: router },
        { provide: AdminAuthService, useValue: auth },
      ],
    });
    service = TestBed.inject(SessionTimeoutService);
    const callbacks: (() => void)[] = [];
    destroy = () => callbacks.forEach((c) => c());
    service.start({ onDestroy: (c: () => void) => callbacks.push(c) } as unknown as DestroyRef);
  });

  afterEach(() => {
    destroy();
    jasmine.clock().uninstall();
    localStorage.clear();
  });

  it('shows the warning after 15 minutes without activity, not before', () => {
    service.activity();
    jasmine.clock().tick(15 * MIN - 1000);
    expect(dialog.open).not.toHaveBeenCalled();
    jasmine.clock().tick(1000);
    expect(dialog.open).toHaveBeenCalledTimes(1);
  });

  it('activity pushes the warning back (activity reported by the interceptor)', () => {
    service.activity();
    jasmine.clock().tick(10 * MIN);
    TestBed.inject(AdminSessionEvents).activity$.next();
    jasmine.clock().tick(10 * MIN);
    expect(dialog.open).not.toHaveBeenCalled();
    jasmine.clock().tick(5 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(1);
  });

  it('Extend Session adopts the new server window and closes the warning', () => {
    service.activity();
    jasmine.clock().tick(15 * MIN);
    closed.next({ kind: 'extended', info: info(Date.now()) });
    expect(auth.logout).not.toHaveBeenCalled();
    jasmine.clock().tick(14 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(1);
    jasmine.clock().tick(1 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(2);
  });

  it('End Session signs out on the server and returns to login', () => {
    service.activity();
    jasmine.clock().tick(15 * MIN);
    closed.next({ kind: 'end' });
    expect(auth.logout).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/admin/login'], { queryParams: { reason: 'ended', returnUrl: '/admin/bookings' } });
  });

  it('no response: the countdown ends the session', () => {
    service.activity();
    jasmine.clock().tick(15 * MIN);
    closed.next({ kind: 'timeout' });
    expect(auth.logout).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/admin/login'], jasmine.objectContaining({ queryParams: jasmine.objectContaining({ reason: 'idle' }) }));
  });

  it('a reload does not restart the window: the server window is used', () => {
    service.sync(info(Date.now(), 14 * MIN)); // idle 14 min according to the server
    jasmine.clock().tick(1 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(1);
  });

  it('logout in another tab signs this tab out too', () => {
    window.dispatchEvent(new StorageEvent('storage', { key: 'fcAdminSessionLogout', newValue: '1' }));
    expect(auth.clear).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/admin/login'], jasmine.objectContaining({ queryParams: jasmine.objectContaining({ reason: 'signed-out' }) }));
    expect(auth.logout).not.toHaveBeenCalled();
  });

  it("activity in another tab moves this tab's window and closes its warning", () => {
    service.activity();
    jasmine.clock().tick(15 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(1);
    const now = Date.now();
    const w = JSON.stringify({ warningAt: now + 15 * MIN, expiresAt: now + 17 * MIN });
    localStorage.setItem('fcAdminSessionWindow', w);
    window.dispatchEvent(new StorageEvent('storage', { key: 'fcAdminSessionWindow', newValue: w }));
    expect(auth.logout).not.toHaveBeenCalled();
    jasmine.clock().tick(14 * MIN);
    expect(dialog.open).toHaveBeenCalledTimes(1);
  });

  it('a session ended by the server goes to login without another logout call', () => {
    TestBed.inject(AdminSessionEvents).ended$.next('revoked');
    expect(auth.logout).not.toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/admin/login'], jasmine.objectContaining({ queryParams: jasmine.objectContaining({ reason: 'revoked' }) }));
  });
});
