import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { Pricing } from '../core/admin.models';
import { PricingComponent } from './pricing.component';

function pricing(overrides: Partial<Pricing> = {}): Pricing {
  return {
    id: 1,
    versionLabel: '2027-v1',
    status: 'DRAFT',
    locked: false,
    childMaxAge: 12,
    adultRegistrationFeePaise: 20000,
    childRegistrationFeePaise: 10000,
    bedGrossPerNightPaise: 30000,
    bedSubsidyPerNightPaise: 15000,
    bedNetPerNightPaise: 15000,
    matGrossPerNightPaise: 10000,
    matSubsidyPerNightPaise: 10000,
    matNetPerNightPaise: 0,
    lockedAt: null,
    lockedBy: null,
    version: 2,
    ...overrides,
  };
}

describe('PricingComponent', () => {
  let fixture: ComponentFixture<PricingComponent>;
  let api: jasmine.SpyObj<AdminApiService>;

  function setup(p: Pricing): HTMLElement {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getPricing', 'updatePricingDraft', 'publishAndLockPricing']);
    api.getPricing.and.returnValue(of(p));
    TestBed.configureTestingModule({
      imports: [PricingComponent],
      providers: [provideNoopAnimations(), { provide: AdminApiService, useValue: api }],
    });
    fixture = TestBed.createComponent(PricingComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows backend amounts including net values', () => {
    const el = setup(pricing());
    const table = el.querySelector('[data-testid=price-table]')!.textContent!;
    expect(table).toContain('₹200.00');
    expect(table).toContain('₹150.00');
    expect(table).toContain('₹0.00');
    expect(el.querySelector('[data-testid=pricing-status]')?.textContent).toContain('Draft');
  });

  it('sends draft edits as integer paise with the version', () => {
    setup(pricing());
    api.updatePricingDraft.and.returnValue(of(pricing({ adultRegistrationFeePaise: 25050, version: 3 })));
    const c = fixture.componentInstance;
    c.form.controls.adultRegistrationFeePaise.setValue('250.50');
    c.form.markAsDirty();
    c.save();
    expect(api.updatePricingDraft).toHaveBeenCalledWith({
      adultRegistrationFeePaise: 25050,
      childRegistrationFeePaise: 10000,
      bedGrossPerNightPaise: 30000,
      bedSubsidyPerNightPaise: 15000,
      matGrossPerNightPaise: 10000,
      matSubsidyPerNightPaise: 10000,
      version: 2,
    });
    expect(c.pricing()?.version).toBe(3);
  });

  it('rejects amounts with more than two decimals before calling the API', () => {
    setup(pricing());
    const c = fixture.componentInstance;
    c.form.controls.childRegistrationFeePaise.setValue('10.001');
    expect(c.form.invalid).toBeTrue();
  });

  it('shows server field errors on the matching input', () => {
    setup(pricing());
    api.updatePricingDraft.and.returnValue(
      throwError(() => new ApiError('VALIDATION_ERROR', 'Please correct the highlighted fields.', 400, {
        bedSubsidyPerNightPaise: 'must not exceed the bed gross rate',
      })),
    );
    fixture.componentInstance.form.markAsDirty();
    fixture.componentInstance.save();
    expect(fixture.componentInstance.err('bedSubsidyPerNightPaise')).toBe('must not exceed the bed gross rate');
  });

  it('is read-only once locked: no edit form and no lock button', () => {
    const el = setup(pricing({ status: 'LOCKED', locked: true, lockedAt: '2026-12-24T10:00:00+05:30', lockedBy: 1 }));
    expect(el.querySelector('[data-testid=draft-form]')).toBeNull();
    expect(el.querySelector('[data-testid=lock]')).toBeNull();
    expect(el.textContent).toContain('cannot be changed');
    expect(el.textContent).toContain('24 Dec 2026, 10:00 IST');
  });
});
