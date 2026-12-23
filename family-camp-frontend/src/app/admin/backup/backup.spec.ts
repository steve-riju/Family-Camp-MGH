import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { BackupStatus } from '../core/admin.models';
import { BACKUP_POLL_MS, BackupComponent } from './backup.component';
import { BackupPasswordDialogComponent } from './backup-password-dialog.component';

const job = (over: Partial<BackupStatus>): BackupStatus => ({
  id: 'b1', state: 'RUNNING', requestedBy: 'Owner One', mine: true, startedAt: '2027-01-10T04:30:00Z',
  finishedAt: null, expiresAt: null, tablesDone: 3, tablesTotal: 30, sizeBytes: null, rows: null,
  fileName: 'family-camp-backup-20270110-1000.zip', ...over,
});

describe('Database backup', () => {
  const http = (): HttpTestingController => TestBed.inject(HttpTestingController);

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(), provideNoopAnimations()],
    });
  });

  afterEach(() => http().verify());

  it('offers to create a backup when none is waiting', () => {
    const fixture = TestBed.createComponent(BackupComponent);
    fixture.detectChanges();
    http().expectOne('/api/v1/admin/backup').flush({ success: true, data: null });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('No backup waiting');
    expect(el.textContent).toContain('Create backup');
    expect(el.textContent).toContain('Keep it private');
  });

  it('polls while running, then offers the download only to the admin who started it', fakeAsync(() => {
    const fixture = TestBed.createComponent(BackupComponent);
    fixture.detectChanges();
    http().expectOne('/api/v1/admin/backup').flush({ success: true, data: job({}) });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Table 3 of 30');

    tick(BACKUP_POLL_MS);
    http().expectOne('/api/v1/admin/backup').flush({
      success: true,
      data: job({ state: 'READY', tablesDone: 30, sizeBytes: 2_621_440, rows: 1234, expiresAt: '2027-01-10T05:00:00Z' }),
    });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Backup ready');
    expect(el.textContent).toContain('2.5 MB');
    expect(el.textContent).toContain('Download ZIP');

    tick(BACKUP_POLL_MS * 3);
    http().expectNone('/api/v1/admin/backup'); // no polling once ready

    fixture.componentInstance.job.set(job({ state: 'READY', mine: false, sizeBytes: 10 }));
    fixture.detectChanges();
    expect(el.textContent).not.toContain('Download ZIP');
    expect(el.textContent).toContain('Only they can download it');
  }));

  it('password dialog sends the password and shows a wrong password on the field', () => {
    const ref = jasmine.createSpyObj<MatDialogRef<BackupPasswordDialogComponent>>('ref', ['close']);
    TestBed.overrideProvider(MatDialogRef, { useValue: ref });
    const fixture = TestBed.createComponent(BackupPasswordDialogComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const input = el.querySelector('input') as HTMLInputElement;
    expect(input.type).toBe('password');
    input.value = 'wrong-one';
    input.dispatchEvent(new Event('input'));
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();

    const req = http().expectOne('/api/v1/admin/backup');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ password: 'wrong-one' });
    req.flush(
      { success: false, error: { code: 'VALIDATION_ERROR', message: 'Please correct the highlighted fields.', fieldErrors: { password: 'The password is incorrect' } } },
      { status: 400, statusText: 'Bad Request' },
    );
    fixture.detectChanges();
    expect(el.textContent).toContain('The password is incorrect');
    expect(ref.close).not.toHaveBeenCalled();

    input.value = 'right-one';
    input.dispatchEvent(new Event('input'));
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    http().expectOne('/api/v1/admin/backup').flush({ success: true, data: job({}) });
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 'b1', state: 'RUNNING' }));
  });
});
