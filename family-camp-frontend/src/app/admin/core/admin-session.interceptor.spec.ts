import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { AdminAuthService } from './admin-auth.service';
import { AdminConnectionService } from './admin-connection.service';
import { AdminSessionEvents, SessionEndReason } from './admin-session-events';
import { adminSessionInterceptor } from './admin-session.interceptor';

describe('adminSessionInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let events: AdminSessionEvents;
  let connection: AdminConnectionService;
  let ended: SessionEndReason[];
  let idle: number;
  let activity: number;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([adminSessionInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
        { provide: AdminAuthService, useValue: { isAuthenticated: () => true } },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    events = TestBed.inject(AdminSessionEvents);
    connection = TestBed.inject(AdminConnectionService);
    ended = [];
    idle = 0;
    activity = 0;
    events.ended$.subscribe((r) => ended.push(r));
    events.idle$.subscribe(() => idle++);
    events.activity$.subscribe(() => activity++);
  });

  afterEach(() => backend.verify());

  const fail = (code: string) => ({ success: false, error: { code, message: 'x' } });

  it('counts a successful admin call as activity', () => {
    http.get('/api/v1/admin/pricing').subscribe();
    backend.expectOne('/api/v1/admin/pricing').flush({ success: true, data: {} });
    expect(activity).toBe(1);
  });

  it('does not count session checks or public calls as activity', () => {
    http.get('/api/v1/admin/auth/session').subscribe();
    backend.expectOne('/api/v1/admin/auth/session').flush({ success: true, data: {} });
    http.get('/api/v1/public/camp').subscribe();
    backend.expectOne('/api/v1/public/camp').flush({ success: true, data: {} });
    expect(activity).toBe(0);
  });

  it('ends the session with the server reason on 401', () => {
    http.get('/api/v1/admin/pricing').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/pricing').flush(fail('ADMIN_SESSION_REVOKED'), { status: 401, statusText: 'U' });
    http.get('/api/v1/admin/pricing').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/pricing').flush(fail('ADMIN_UNAUTHENTICATED'), { status: 401, statusText: 'U' });
    expect(ended).toEqual(['revoked', 'expired']);
  });

  it('shows the warning (not a sign-out) when the server reports an idle session', () => {
    http.get('/api/v1/admin/pricing').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/pricing').flush(fail('ADMIN_SESSION_IDLE'), { status: 401, statusText: 'U' });
    expect(idle).toBe(1);
    expect(ended).toEqual([]);
  });

  it('leaves auth endpoints alone (the login form shows the error itself)', () => {
    http.post('/api/v1/admin/auth/login', {}).subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/auth/login').flush(fail('ADMIN_LOGIN_FAILED'), { status: 401, statusText: 'U' });
    expect(ended).toEqual([]);
  });

  it('treats an unreachable server as a connection problem, not a sign-out', () => {
    http.get('/api/v1/admin/pricing').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/pricing').error(new ProgressEvent('error'));
    expect(connection.down()).toBeTrue();
    expect(ended).toEqual([]);
    http.get('/api/v1/admin/bookings').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/bookings').flush(fail('INTERNAL_ERROR'), { status: 503, statusText: 'Unavailable' });
    expect(connection.down()).toBeTrue();
    http.get('/api/v1/admin/bookings').subscribe();
    backend.expectOne('/api/v1/admin/bookings').flush({ success: true, data: {} });
    expect(connection.down()).toBeFalse();
  });
});
