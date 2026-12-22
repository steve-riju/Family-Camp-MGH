import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { CampSettings } from '../core/admin.models';
import { RegistrationSettingsComponent } from './registration-settings.component';

function settings(overrides: Partial<CampSettings> = {}): CampSettings {
  return {
    eventName: 'Family Camp 2027',
    registrationOpensAt: '2026-12-26T00:00:00+05:30',
    registrationClosesAt: '2027-01-15T23:59:00+05:30',
    registrationClosesAtExclusive: '2027-01-16T00:00:00+05:30',
    registrationMode: 'SCHEDULED',
    modeReason: null,
    registrationState: 'PRICING_NOT_LOCKED',
    pricingLocked: false,
    publicHelpPhone: null,
    publicHelpEmail: null,
    termsVersion: null,
    businessZone: 'Asia/Kolkata',
    campDates: ['2027-01-15', '2027-01-16', '2027-01-17'],
    accommodationNights: ['2027-01-15', '2027-01-16'],
    updatedAt: null,
    updatedBy: null,
    version: 3,
    ...overrides,
  };
}

describe('RegistrationSettingsComponent', () => {
  let fixture: ComponentFixture<RegistrationSettingsComponent>;
  let api: jasmine.SpyObj<AdminApiService>;

  function setup(s: CampSettings): HTMLElement {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getSettings', 'updateRegistrationWindow']);
    api.getSettings.and.returnValue(of(s));
    TestBed.configureTestingModule({
      imports: [RegistrationSettingsComponent],
      providers: [provideNoopAnimations(), { provide: AdminApiService, useValue: api }],
    });
    fixture = TestBed.createComponent(RegistrationSettingsComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows the state and window in IST with pause and close actions', () => {
    const el = setup(settings());
    expect(el.querySelector('[data-testid=state]')?.textContent).toContain('Cannot open: pricing not locked');
    expect(el.textContent).toContain('26 Dec 2026, 00:00 IST');
    expect(el.textContent).toContain('15 Jan 2027, 23:59 IST');
    expect(el.querySelector('[data-testid=pause]')).not.toBeNull();
    expect(el.querySelector('[data-testid=reopen]')).toBeNull();
    expect(el.querySelector('[data-testid=close]')).not.toBeNull();
  });

  it('offers reopen when paused', () => {
    const el = setup(settings({ registrationMode: 'PAUSED', registrationState: 'PAUSED', modeReason: 'Venue issue' }));
    expect(el.querySelector('[data-testid=reopen]')).not.toBeNull();
    expect(el.querySelector('[data-testid=pause]')).toBeNull();
    expect(el.textContent).toContain('Venue issue');
  });

  it('offers only reopen once closed permanently (A6)', () => {
    const el = setup(settings({ registrationMode: 'CLOSED_PERMANENTLY', registrationState: 'CLOSED_PERMANENTLY' }));
    expect(el.querySelector('[data-testid=pause]')).toBeNull();
    expect(el.querySelector('[data-testid=reopen]')).not.toBeNull();
    expect(el.querySelector('[data-testid=close]')).toBeNull();
    expect(fixture.componentInstance.windowForm.disabled).toBeTrue();
    expect(el.textContent).toContain('Reopen it to change the window');
  });

  it('sends window changes as IST local times with reason and version', () => {
    setup(settings());
    api.updateRegistrationWindow.and.returnValue(of(settings({ registrationClosesAt: '2027-01-14T17:59:00+05:30', version: 4 })));
    const form = fixture.componentInstance.windowForm;
    form.patchValue({ closesAt: '2027-01-14T17:59', reason: ' Close early ' });
    form.markAsDirty();
    fixture.componentInstance.saveWindow();
    expect(api.updateRegistrationWindow).toHaveBeenCalledWith({
      opensAt: '2026-12-26T00:00:00',
      closesAt: '2027-01-14T17:59:00',
      reason: 'Close early',
      version: 3,
    });
    expect(fixture.componentInstance.settings()?.version).toBe(4);
  });
});
