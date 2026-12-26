import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter, Router } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { BookingDraftService } from '../core/booking-draft.service';
import { PublicCamp } from '../core/public.models';
import { RegisterComponent } from './register.component';

const camp: PublicCamp = {
  eventName: 'Family Camp 2027', eventDates: ['2027-01-15', '2027-01-16', '2027-01-17'],
  accommodationNights: ['2027-01-15', '2027-01-16'], registrationOpensAt: '', registrationClosesAt: '',
  registrationStatus: 'OPEN', registrationOpen: true, publicHelpPhone: null, publicHelpEmail: null,
  termsVersion: 'T1', childMaxAge: 12, holdMinutes: 5, languages: ['en', 'ta'], currency: 'INR',
};

describe('RegisterComponent', () => {
  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [RegisterComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), provideNoopAnimations()],
    });
  });

  function create() {
    const fixture = TestBed.createComponent(RegisterComponent);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/v1/public/camp').flush({ success: true, data: camp });
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  function fill(c: RegisterComponent) {
    c.form.patchValue({ primaryMobile: '98765 43210', confirmMobile: '+919876543210' });
    c.participants.at(0).patchValue({
      fullName: ' Adult ', age: 30, gender: 'MALE', churchName: 'MGH', place: 'Madurai',
      attendance: { '2027-01-15': true, '2027-01-17': true },
      needsAccommodation: 'yes', accommodationType: 'MAT', nightChoice: 'ALL',
    });
  }

  it('builds the API request: adult mat uses own dormitory (A3), both nights, attendance kept separate', () => {
    const c = create();
    fill(c);
    expect(c.form.valid).toBeTrue();
    const req = c.toRequest();
    expect(req.participants[0]).toEqual(jasmine.objectContaining({
      fullName: 'Adult', age: 30, attendanceDates: ['2027-01-15', '2027-01-17'], accommodationType: 'MAT',
      matDormitory: 'MALE', accommodationNights: ['2027-01-15', '2027-01-16'], accommodationPreference: null,
    }));
    expect(req.email).toBeNull();
  });

  it('requires a dormitory for a child on a mat and blocks mismatched mobiles', () => {
    const c = create();
    fill(c);
    c.participants.at(0).patchValue({ age: 8 });
    expect(c.participants.at(0).hasError('matDormitory')).toBeTrue();
    c.participants.at(0).patchValue({ matDormitory: 'FEMALE', nightChoice: '2027-01-16' });
    expect(c.toRequest().participants[0].matDormitory).toBe('FEMALE');
    expect(c.toRequest().participants[0].accommodationNights).toEqual(['2027-01-16']);
    c.form.patchValue({ confirmMobile: '9876543211' });
    expect(c.form.hasError('mobileMismatch')).toBeTrue();
  });

  it('saves the draft and moves to review only when valid', () => {
    const c = create();
    const router = TestBed.inject(Router);
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    c.review();
    expect(nav).not.toHaveBeenCalled();
    fill(c);
    c.review();
    expect(nav).toHaveBeenCalledWith(['/booking/review']);
    expect(TestBed.inject(BookingDraftService).request()?.participants.length).toBe(1);
  });

  it('copies church and place when "same church" is enabled', () => {
    const c = create();
    fill(c);
    c.addParticipant();
    c.form.patchValue({ sameChurch: true });
    c.onSameChurchToggle(true);
    expect(c.participants.at(1).value.churchName).toBe('MGH');
    c.addParticipant();
    expect(c.participants.at(2).value.place).toBe('Madurai');
  });

  it('asks inline (no browser dialog) before replacing a different church or place', () => {
    const confirmSpy = spyOn(window, 'confirm');
    const fixture = TestBed.createComponent(RegisterComponent);
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/v1/public/camp').flush({ success: true, data: camp });
    fixture.detectChanges();
    const c = fixture.componentInstance;
    const el: HTMLElement = fixture.nativeElement;
    fill(c);
    c.addParticipant();
    c.participants.at(1).patchValue({ churchName: 'Other church', place: 'Trichy' });
    c.form.patchValue({ sameChurch: true });
    c.onSameChurchToggle(true);
    fixture.detectChanges();
    expect(confirmSpy).not.toHaveBeenCalled();
    expect(el.textContent).toContain('register.sameChurchConfirm');
    expect(c.participants.at(1).value.churchName).toBe('Other church'); // nothing replaced yet

    // "Keep their details": nothing changes and the option is switched off again
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('register.sameChurchKeep')) as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(c.form.value.sameChurch).toBeFalse();
    expect(c.participants.at(1).value.churchName).toBe('Other church');
    expect(el.textContent).not.toContain('register.sameChurchConfirm');

    // "Replace": copies the first participant's church and place
    c.form.patchValue({ sameChurch: true });
    c.onSameChurchToggle(true);
    fixture.detectChanges();
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('register.sameChurchReplace')) as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(c.participants.at(1).value).toEqual(jasmine.objectContaining({ churchName: 'MGH', place: 'Madurai' }));
    expect(c.form.value.sameChurch).toBeTrue();
    expect(el.textContent).not.toContain('register.sameChurchConfirm');
  });
});
