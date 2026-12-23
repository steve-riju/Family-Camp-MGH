import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AdminAuthService } from './admin-auth.service';

describe('AdminAuthService', () => {
  let service: AdminAuthService;
  let http: HttpTestingController;
  const me = { id: 1, username: 'admin', displayName: 'Admin', usingInitialPassword: false };

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(AdminAuthService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('fetches the CSRF cookie before posting credentials', () => {
    let result: unknown;
    service.login('admin', 'secret-pass').subscribe((r) => (result = r));
    http.expectOne({ method: 'GET', url: '/api/v1/admin/auth/csrf' }).flush({ success: true, data: {} });
    const login = http.expectOne({ method: 'POST', url: '/api/v1/admin/auth/login' });
    expect(login.request.body).toEqual({ username: 'admin', password: 'secret-pass' });
    login.flush({ success: true, data: me });
    expect(result).toEqual(me);
    expect(service.isAuthenticated()).toBeTrue();
    expect(service.admin()?.displayName).toBe('Admin');
  });

  it('me() clears the session when the server says unauthenticated', () => {
    let result: unknown = 'unset';
    service.me().subscribe((r) => (result = r));
    http.expectOne('/api/v1/admin/auth/me').flush(
      { success: false, error: { code: 'ADMIN_UNAUTHENTICATED', message: 'x' } },
      { status: 401, statusText: 'Unauthorized' },
    );
    expect(result).toBeNull();
    expect(service.isAuthenticated()).toBeFalse();
  });

  it('me() rethrows connection failures instead of treating them as signed out', () => {
    let failed = false;
    service.me().subscribe({ error: () => (failed = true) });
    http.expectOne('/api/v1/admin/auth/me').error(new ProgressEvent('error'));
    expect(failed).toBeTrue();
  });

  it('changePassword posts the three fields and refreshes the admin', () => {
    service.changePassword({ currentPassword: 'a', newPassword: 'bbbbbbbb', confirmPassword: 'bbbbbbbb' }).subscribe();
    const req = http.expectOne({ method: 'POST', url: '/api/v1/admin/auth/password' });
    expect(req.request.body).toEqual({ currentPassword: 'a', newPassword: 'bbbbbbbb', confirmPassword: 'bbbbbbbb' });
    req.flush({ success: true, data: { ...me, usingInitialPassword: false } });
    expect(service.admin()?.usingInitialPassword).toBeFalse();
  });

  it('logout clears the local session even if the call fails', () => {
    service.login('admin', 'pw').subscribe();
    http.expectOne('/api/v1/admin/auth/csrf').flush({ success: true, data: {} });
    http.expectOne('/api/v1/admin/auth/login').flush({ success: true, data: me });
    service.logout().subscribe();
    http.expectOne('/api/v1/admin/auth/logout').flush({}, { status: 500, statusText: 'err' });
    expect(service.isAuthenticated()).toBeFalse();
  });
});
