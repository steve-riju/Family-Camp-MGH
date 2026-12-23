import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminAuthService } from '../core/admin-auth.service';
import { AccountComponent } from './account.component';

describe('AccountComponent', () => {
  let auth: jasmine.SpyObj<AdminAuthService>;

  function setup() {
    auth = jasmine.createSpyObj<AdminAuthService>('AdminAuthService', ['changePassword', 'admin']);
    auth.admin.and.returnValue({ id: 1, username: 'helper', displayName: 'New Helper', usingInitialPassword: true });
    TestBed.configureTestingModule({
      imports: [AccountComponent],
      providers: [provideHttpClient(), provideNoopAnimations(), { provide: AdminAuthService, useValue: auth }],
    });
    const fixture = TestBed.createComponent(AccountComponent);
    fixture.detectChanges();
    return fixture;
  }

  function fill(el: HTMLElement, values: string[]) {
    el.querySelectorAll('input').forEach((input, i) => {
      (input as HTMLInputElement).value = values[i];
      input.dispatchEvent(new Event('input'));
    });
  }

  it('shows the initial-password warning and blocks mismatched confirmation locally', () => {
    const fixture = setup();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Still using the shared initial password');
    fill(el, ['old-pass', 'brand-new-pass', 'different-pass']);
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(auth.changePassword).not.toHaveBeenCalled();
    expect(el.textContent).toContain('The new passwords do not match');
  });

  it('shows the server message on the right field', () => {
    const fixture = setup();
    auth.changePassword.and.returnValue(throwError(() =>
      new ApiError('VALIDATION_ERROR', 'Please correct the highlighted fields.', 400, { currentPassword: 'The current password is incorrect' })));
    const el: HTMLElement = fixture.nativeElement;
    fill(el, ['wrong', 'brand-new-pass', 'brand-new-pass']);
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el.textContent).toContain('The current password is incorrect');
  });

  it('confirms success and clears the form', () => {
    const fixture = setup();
    auth.changePassword.and.returnValue(of({ id: 1, username: 'helper', displayName: 'New Helper', usingInitialPassword: false }));
    const el: HTMLElement = fixture.nativeElement;
    fill(el, ['old-pass', 'brand-new-pass', 'brand-new-pass']);
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(auth.changePassword).toHaveBeenCalledWith({ currentPassword: 'old-pass', newPassword: 'brand-new-pass', confirmPassword: 'brand-new-pass' });
    expect(el.textContent).toContain('Password changed');
    expect((el.querySelector('input') as HTMLInputElement).value).toBe('');
  });
});
