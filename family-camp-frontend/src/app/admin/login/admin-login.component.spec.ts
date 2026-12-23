import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from '../core/admin-auth.service';
import { AdminLoginComponent } from './admin-login.component';

describe('AdminLoginComponent', () => {
  let fixture: ComponentFixture<AdminLoginComponent>;
  let auth: jasmine.SpyObj<AdminAuthService>;
  let router: Router;

  function setup(returnUrl: string | null): void {
    auth = jasmine.createSpyObj<AdminAuthService>('AdminAuthService', ['login']);
    TestBed.configureTestingModule({
      imports: [AdminLoginComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        { provide: AdminAuthService, useValue: auth },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { queryParamMap: convertToParamMap(returnUrl ? { returnUrl } : {}) } },
        },
      ],
    });
    fixture = TestBed.createComponent(AdminLoginComponent);
    router = TestBed.inject(Router);
    spyOn(router, 'navigateByUrl').and.resolveTo(true);
    fixture.detectChanges();
  }

  function submit(): void {
    fixture.componentInstance.form.setValue({ username: ' admin ', password: 'pw-1234567890' });
    fixture.componentInstance.submit();
    fixture.detectChanges();
  }

  it('shows the generic server message and clears the password on failure', () => {
    setup(null);
    auth.login.and.returnValue(
      throwError(() => new ApiError('ADMIN_LOGIN_FAILED', 'Invalid username or password, or the account is temporarily locked.', 401)),
    );
    submit();
    expect(auth.login).toHaveBeenCalledWith('admin', 'pw-1234567890');
    const alert = (fixture.nativeElement as HTMLElement).querySelector('[role=alert]');
    expect(alert?.textContent).toContain('Invalid username or password');
    expect(fixture.componentInstance.form.controls.password.value).toBe('');
  });

  it('returns to the requested admin page after sign-in', () => {
    setup('/admin/pricing');
    auth.login.and.returnValue(of({ id: 1, username: 'admin', displayName: 'Admin', usingInitialPassword: false }));
    submit();
    expect(router.navigateByUrl).toHaveBeenCalledWith('/admin/pricing');
  });

  it('never redirects outside the admin area', () => {
    setup('https://evil.example/phish');
    auth.login.and.returnValue(of({ id: 1, username: 'admin', displayName: 'Admin', usingInitialPassword: false }));
    submit();
    expect(router.navigateByUrl).toHaveBeenCalledWith('/admin');
  });
});
