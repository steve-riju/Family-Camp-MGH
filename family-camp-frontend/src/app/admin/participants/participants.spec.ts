import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { ParticipantPage } from '../core/admin.models';
import { ParticipantsComponent } from './participants.component';

const PAGE: ParticipantPage = {
  total: 1, page: 0, size: 25,
  items: [{
    id: 7, fullName: 'Ravi Kumar', age: 40, ageCategory: 'ADULT', gender: 'MALE', churchName: 'MGH', place: 'Madurai',
    status: 'ACTIVE', bookingReference: 'FC27-ABC234', bookingStatus: 'CONFIRMED', attendanceDates: ['2027-01-15'],
    accommodationType: 'MAT', pool: 'MALE', possibleDuplicate: true,
    nights: [{ night: '2027-01-15', status: 'CONFIRMED', room: null }, { night: '2027-01-16', status: 'CONFIRMED', room: 'Block A, Ground, M1' }],
  }],
};

describe('ParticipantsComponent', () => {
  let api: jasmine.SpyObj<AdminApiService>;

  function create(params: Record<string, string>) {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getParticipants']);
    api.getParticipants.and.returnValue(of(PAGE));
    TestBed.configureTestingModule({
      imports: [ParticipantsComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api },
        { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(convertToParamMap(params)).asObservable() } }],
    });
    const f = TestBed.createComponent(ParticipantsComponent);
    f.detectChanges();
    return f;
  }

  it('searches with the filters from the URL and shows rooms, waiting nights and the duplicate flag', () => {
    const f = create({ q: 'ravi', accommodation: 'MAT_MALE', duplicates: 'true', page: '1' });
    const [filters, page, size] = api.getParticipants.calls.mostRecent().args;
    expect(filters).toEqual(jasmine.objectContaining({ q: 'ravi', accommodation: 'MAT_MALE', duplicates: true, scope: '' }));
    expect(page).toBe(1);
    expect(size).toBe(25);
    const text = (f.nativeElement as HTMLElement).textContent!;
    expect(text).toContain('Ravi Kumar');
    expect(text).toContain('Possible duplicate');
    expect(text).toContain('Awaiting room');
    expect(text).toContain('Block A, Ground, M1');
    expect(text).toContain('1 participant');
  });

  it('opens the participant inside their booking', () => {
    const f = create({});
    const nav = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    f.componentInstance.open(PAGE.items[0]);
    expect(nav).toHaveBeenCalledWith(['/admin/bookings', 'FC27-ABC234'], { fragment: 'p-7' });
  });
});
