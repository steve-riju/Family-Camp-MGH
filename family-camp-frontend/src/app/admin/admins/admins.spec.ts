import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { AdminAccount } from '../core/admin.models';
import { AddAdminDialogComponent, RemoveAdminDialogComponent } from './admin-dialogs.component';
import { AdminsComponent } from './admins.component';

const account = (over: Partial<AdminAccount>): AdminAccount => ({
  id: 2, username: 'helper', displayName: 'New Helper', email: null, status: 'ACTIVE', usingInitialPassword: true,
  you: false, lastLoginAt: null, createdAt: '2026-12-23T00:00:00Z', version: 0, ...over,
});

describe('Admin management', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(), provideNoopAnimations()],
    });
  });

  it('lists admins, marks you, and offers Remove only for others', () => {
    const fixture = TestBed.createComponent(AdminsComponent);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/v1/admin/admins').flush({
      success: true,
      data: [account({ id: 1, username: 'owner', displayName: 'Owner One', you: true, usingInitialPassword: false }),
        account({}), account({ id: 3, username: 'gone', displayName: 'Old Admin', status: 'DISABLED' })],
    });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelectorAll('.am-remove').length).toBe(1);
    expect(el.textContent).toContain('You');
    expect(el.textContent).toContain('Initial password');
    expect(el.textContent).toContain('Removed');
  });

  it('remove dialog stays disabled until the username is typed, then sends the version', () => {
    const ref = jasmine.createSpyObj<MatDialogRef<RemoveAdminDialogComponent>>('ref', ['close']);
    TestBed.overrideProvider(MAT_DIALOG_DATA, { useValue: account({ version: 4 }) });
    TestBed.overrideProvider(MatDialogRef, { useValue: ref });
    const fixture = TestBed.createComponent(RemoveAdminDialogComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const button = el.querySelector('button[type=submit]') as HTMLButtonElement;
    expect(button.disabled).toBeTrue();
    const inputs = el.querySelectorAll('input');
    (inputs[inputs.length - 1] as HTMLInputElement).value = 'HELPER';
    inputs[inputs.length - 1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(button.disabled).toBeFalse();
    button.click();
    const req = TestBed.inject(HttpTestingController).expectOne('/api/v1/admin/admins/2/disable');
    expect(req.request.body).toEqual({ version: 4, reason: null });
    req.flush({ success: true, data: account({ status: 'DISABLED' }) });
    expect(ref.close).toHaveBeenCalled();
  });

  it('add dialog never asks for a password and shows server field errors', () => {
    const ref = jasmine.createSpyObj<MatDialogRef<AddAdminDialogComponent>>('ref', ['close']);
    TestBed.overrideProvider(MatDialogRef, { useValue: ref });
    const fixture = TestBed.createComponent(AddAdminDialogComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('input[type=password]')).toBeNull();
    const [name, user] = Array.from(el.querySelectorAll('input')) as HTMLInputElement[];
    name.value = 'New Helper';
    name.dispatchEvent(new Event('input'));
    user.value = 'helper';
    user.dispatchEvent(new Event('input'));
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    const req = TestBed.inject(HttpTestingController).expectOne('/api/v1/admin/admins');
    expect(req.request.body).toEqual({ displayName: 'New Helper', username: 'helper', email: null });
    req.flush({ success: false, error: { code: 'VALIDATION_ERROR', message: 'Please correct the highlighted fields.',
      fieldErrors: { username: 'This username is already in use' } } }, { status: 400, statusText: 'Bad' });
    fixture.detectChanges();
    expect(el.textContent).toContain('This username is already in use');
    expect(ref.close).not.toHaveBeenCalled();
  });
});
