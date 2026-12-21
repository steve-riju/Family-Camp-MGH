import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { adminSessionInterceptor } from './admin-session.interceptor';
import { AdminAuthService } from './admin-auth.service';

describe('adminSessionInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let router: Router;
  let auth: AdminAuthService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([adminSessionInterceptor, apiErrorInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    auth = TestBed.inject(AdminAuthService);
    spyOn(router, 'navigate').and.resolveTo(true);
    spyOn(auth, 'clear').and.callThrough();
  });

  afterEach(() => backend.verify());

  const unauthorized = { success: false, error: { code: 'ADMIN_UNAUTHENTICATED', message: 'Authentication is required.' } };

  it('sends the admin to login when an admin API returns 401', () => {
    http.get('/api/v1/admin/pricing').subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/pricing').flush(unauthorized, { status: 401, statusText: 'Unauthorized' });
    expect(auth.clear).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalledWith(['/admin/login'], jasmine.anything());
  });

  it('leaves auth endpoints alone (the login form shows the error itself)', () => {
    http.post('/api/v1/admin/auth/login', {}).subscribe({ error: () => undefined });
    backend.expectOne('/api/v1/admin/auth/login').flush(unauthorized, { status: 401, statusText: 'Unauthorized' });
    expect(router.navigate).not.toHaveBeenCalled();
  });
});
