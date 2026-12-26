import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatButtonModule } from '@angular/material/button';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import en from '../../../public/i18n/en.json';

import { apiErrorInterceptor } from '../core/api/api-error.interceptor';
import { BookingDraftService } from './core/booking-draft.service';
import { BookingRequest, PublicCamp, Quote } from './core/public.models';
import { HomeComponent } from './home/home.component';
import { RegisterComponent } from './register/register.component';
import { PUBLIC_FORM_FIELD_DEFAULTS } from './public.routes';
import { ReviewComponent } from './review/review.component';

/** Regression tests for the QA report of 26 Dec 2026 (finding ids in each test name). */

const CAMP: PublicCamp = {
  eventName: 'Family Camp 2027', eventDates: ['2027-01-15', '2027-01-16', '2027-01-17'],
  accommodationNights: ['2027-01-15', '2027-01-16'], registrationOpensAt: '', registrationClosesAt: '',
  registrationStatus: 'OPEN', registrationOpen: true, publicHelpPhone: null, publicHelpEmail: null,
  termsVersion: 'T1', childMaxAge: 12, holdMinutes: 5, languages: ['en', 'ta'], currency: 'INR',
};

const REQUEST: BookingRequest = {
  primaryMobile: '98765 43210', confirmMobile: '98765 43210', additionalMobile: null, email: null, preferredLanguage: 'en',
  participants: [{
    fullName: 'Child One', age: 8, gender: 'FEMALE', churchName: 'MGH', place: 'Madurai',
    attendanceDates: ['2027-01-15'], accommodationType: null, matDormitory: null, accommodationNights: [],
    accommodationPreference: null,
  }],
};

const QUOTE_NO_SUBSIDY: Quote = {
  currency: 'INR', registrationTotal: 10000, accommodationGross: 0, accommodationSubsidy: 0, grossTotal: 10000,
  subsidyTotal: 0, payableTotal: 10000, allAvailable: true, availability: [],
  subsidyOptOut: false, subsidyWaived: 0, subsidyAvailable: 0, accommodationNet: 0, giftAmount: 0, feesTotal: 10000,
  participants: [{
    participantIndex: 0, ageCategory: 'CHILD', registrationFee: 10000, accommodationType: null, nightCount: 0,
    accommodationGross: 0, accommodationSubsidy: 0, accommodationSubsidyWaived: 0, accommodationNet: 0, participantPayable: 10000, lines: [],
  }],
};

function configure(imports: unknown[]) {
  sessionStorage.clear();
  TestBed.configureTestingModule({
    imports: [...imports, TranslateModule.forRoot()],
    providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
      provideRouter([]), provideNoopAnimations(), PUBLIC_FORM_FIELD_DEFAULTS],
  });
  return TestBed.inject(HttpTestingController);
}

describe('QA fixes – registration form', () => {
  function create() {
    const http = configure([RegisterComponent]);
    const fixture = TestBed.createComponent(RegisterComponent);
    document.body.appendChild(fixture.nativeElement);
    fixture.detectChanges();
    http.expectOne('/api/v1/public/camp').flush({ success: true, data: CAMP });
    fixture.detectChanges();
    return { fixture, c: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  }

  afterEach(() => document.querySelectorAll('app-register').forEach((e) => e.remove()));

  it('D-04: gender, days and accommodation groups are marked required (visually and for screen readers)', () => {
    const { el } = create();
    const legends = Array.from(el.querySelectorAll('legend'));
    for (const key of ['participant.gender', 'participant.attendance', 'participant.needAccommodation']) {
      const legend = legends.find((l) => l.textContent?.includes(key))!;
      expect(legend.querySelector('.req-mark')?.textContent).withContext(key).toBe('*');
      expect(legend.textContent).withContext(key).toContain('validation.requiredGroup');
    }
    expect(el.querySelectorAll('mat-radio-group[aria-required="true"]').length).toBe(2);
  });

  it('D-05: a decimal age says "whole years"; an out-of-range age keeps the range message', () => {
    const { fixture, c, el } = create();
    const age = c.participants.at(0).get('age')!;
    age.setValue(12.5 as never);
    age.markAsTouched();
    fixture.detectChanges();
    expect(el.textContent).toContain('validation.ageWhole');
    age.setValue(-1 as never);
    fixture.detectChanges();
    expect(el.textContent).toContain('validation.age');
    expect(el.textContent).not.toContain('validation.ageWhole');
  });

  it('D-06: a character counter appears near the limit instead of stopping silently', () => {
    const { fixture, c, el } = create();
    c.participants.at(0).patchValue({ churchName: 'x'.repeat(100) });
    fixture.detectChanges();
    expect(el.textContent).not.toContain('/150');
    c.participants.at(0).patchValue({ churchName: 'x'.repeat(150) });
    fixture.detectChanges();
    expect(el.textContent).toContain('150/150');
  });

  it('D-09: two-line hints/errors no longer spill into the next row; boxes in a row stay level', async () => {
    const { fixture, c, el } = create();
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en as never);
    translate.use('en');
    (el.querySelector('.page') as HTMLElement).style.width = '640px';
    c.form.patchValue({ primaryMobile: '123', email: 'a@example.com', additionalMobile: '123' });
    c.touchContact();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const fields = Array.from(el.querySelectorAll('.mat-mdc-form-field')).slice(0, 4);
    const rows = new Map<number, DOMRect[]>();
    for (const field of fields) {
      const host = field.getBoundingClientRect();
      const box = field.querySelector('.mat-mdc-text-field-wrapper')!.getBoundingClientRect();
      for (const msg of Array.from(field.querySelectorAll('mat-error, mat-hint'))) {
        expect(msg.getBoundingClientRect().bottom).toBeLessThanOrEqual(host.bottom + 0.5);
      }
      rows.set(Math.round(box.top), [...(rows.get(Math.round(box.top)) ?? []), box]);
    }
    expect(rows.size).toBe(2); // two fields per row
    for (const boxes of rows.values()) {
      expect(boxes.length).toBe(2);
      expect(Math.abs(boxes[0].height - boxes[1].height)).toBeLessThan(1);
    }
    // a two-line message really is present, so the test exercises the overflow case
    const longest = Math.max(...fields.map((f) => f.querySelector('mat-error, mat-hint')?.getBoundingClientRect().height ?? 0));
    expect(longest).toBeGreaterThan(30);
  });
});

describe('QA fixes – review page', () => {
  function create(request: BookingRequest) {
    const http = configure([ReviewComponent]);
    TestBed.inject(BookingDraftService).setRequest(request);
    const fixture = TestBed.createComponent(ReviewComponent);
    fixture.detectChanges();
    http.match('/api/v1/public/camp').forEach((r) => r.flush({ success: true, data: CAMP }));
    http.expectOne('/api/v1/public/booking-quotes').flush({ success: true, data: QUOTE_NO_SUBSIDY });
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('D-10: no "−₹0" subsidy line when there is no subsidy', () => {
    const el = create(REQUEST);
    expect(el.textContent).not.toContain('price.subsidyTotal');
    expect(el.textContent).not.toContain('price.subsidy');
    expect(el.textContent).not.toContain('−');
    expect(el.textContent).toContain('price.payable');
  });

  it('D-14: shows the contact details with an edit link before payment', () => {
    const el = create({ ...REQUEST, email: 'family@example.com', additionalMobile: '91234 56789' });
    const contact = el.querySelector('.pub-contact')!;
    expect(contact.textContent).toContain('98765 43210');
    expect(contact.textContent).toContain('family@example.com');
    expect(contact.textContent).toContain('91234 56789');
    const edit = Array.from(el.querySelectorAll('a')).find((a) => a.textContent?.includes('review.edit'))!;
    expect(edit.getAttribute('href')).toBe('/register');
  });

  it('D-14: an absent email is shown as "not given"', () => {
    const el = create(REQUEST);
    expect(el.querySelector('.pub-contact')!.textContent).toContain('review.notGiven');
  });
});

describe('QA fixes – home page', () => {
  it('speakers and the hero heading show before the camp API answers (D-15); the map waits until near view', () => {
    const http = configure([HomeComponent]);
    const fixture = TestBed.createComponent(HomeComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('.hero__title')!.textContent).toContain('home.heading');
    const speakers = Array.from(el.querySelectorAll('.speaker'));
    expect(speakers.length).toBe(2);
    expect(speakers[0].textContent).toContain('home.speakers.christonPrabhu.name');
    expect(speakers[0].textContent).toContain('home.speakers.christonPrabhu.place');
    expect(speakers[0].querySelector('.speaker__mark')!.textContent!.trim()).toBe('CP');
    expect(speakers[1].textContent).toContain('home.speakers.salaman.name');
    expect(speakers[1].querySelector('.speaker__mark')!.textContent!.trim()).toBe('S');
    expect(el.querySelector('iframe')).toBeNull(); // not attached to the page, so never near the screen
    http.match(() => true).forEach((r) => r.flush({ success: true, data: null }));
  });
});

@Component({
  standalone: true,
  imports: [MatButtonModule],
  template: `<main class="site-main"><button mat-flat-button type="button">Next</button>
    <a href="/privacy">Privacy notice</a></main>`,
})
class PublicButtonHost {}

describe('QA fixes – focus and touch targets', () => {
  it('D-07 / D-08 / D-12: Material buttons show a focus ring, are 44px tall, plain links use the site colour', () => {
    TestBed.configureTestingModule({ imports: [PublicButtonHost], providers: [provideNoopAnimations()] });
    const fixture = TestBed.createComponent(PublicButtonHost);
    document.body.appendChild(fixture.nativeElement);
    fixture.detectChanges();
    const button = fixture.nativeElement.querySelector('button') as HTMLButtonElement;
    expect(button.getBoundingClientRect().height).toBeGreaterThanOrEqual(44);
    button.focus();
    if (button.matches(':focus-visible')) {
      expect(getComputedStyle(button).outlineStyle).toBe('solid');
      expect(parseFloat(getComputedStyle(button).outlineWidth)).toBeGreaterThanOrEqual(2);
    }
    const link = fixture.nativeElement.querySelector('a') as HTMLAnchorElement;
    expect(getComputedStyle(link).color).toBe('rgb(21, 68, 52)'); // --leaf-deep, not browser blue
    fixture.nativeElement.remove();
  });
});
