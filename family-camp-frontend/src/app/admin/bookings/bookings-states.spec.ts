import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject, NEVER, of, throwError } from 'rxjs';

import { ApiError } from '../../core/api/api-response';
import { AdminApiService } from '../core/admin-api.service';
import { BookingPage } from '../core/admin.models';
import { BookingsListComponent } from './bookings-list.component';

const EMPTY: BookingPage = { total: 0, page: 0, size: 25, items: [] };

describe('BookingsListComponent – loading, empty and error states', () => {
  let api: jasmine.SpyObj<AdminApiService>;

  function setup(params: Record<string, string>) {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getBookings']);
    TestBed.configureTestingModule({
      imports: [BookingsListComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api },
        { provide: ActivatedRoute, useValue: { queryParamMap: new BehaviorSubject(convertToParamMap(params)).asObservable() } }],
    });
  }

  function render() {
    const fixture = TestBed.createComponent(BookingsListComponent);
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  it('first load shows a table skeleton, not a blank page', () => {
    setup({});
    api.getBookings.and.returnValue(NEVER);
    const { el } = render();
    expect(el.querySelector('.skel[data-kind="table"]')).not.toBeNull();
    expect(el.textContent).toContain('Loading bookings…');
  });

  it('tells "no bookings yet" apart from "no matches for these filters"', () => {
    setup({});
    api.getBookings.and.returnValue(of(EMPTY));
    let { el } = render();
    expect(el.querySelector('.state-panel[data-kind="empty"]')!.textContent).toContain('No bookings yet');
    TestBed.resetTestingModule();
    setup({ q: 'nobody' });
    api.getBookings.and.returnValue(of(EMPTY));
    ({ el } = render());
    const panel = el.querySelector('.state-panel[data-kind="no-results"]')!;
    expect(panel.textContent).toContain('No bookings match these filters');
    expect(panel.textContent).toContain('Clear filters');
  });

  it('a failed load explains itself, keeps the session, and retries on request', () => {
    setup({});
    api.getBookings.and.returnValues(
      throwError(() => new ApiError('SERVICE_UNAVAILABLE', 'down', 503)),
      of(EMPTY),
    );
    const { fixture, el } = render();
    const panel = el.querySelector('.state-panel[data-kind="error"]')!;
    expect(panel.textContent).toContain("Bookings couldn't be loaded");
    expect(panel.textContent).toContain('still signed in');
    (Array.from(panel.querySelectorAll('button')).find((b) => b.textContent?.includes('Try again')) as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.getBookings).toHaveBeenCalledTimes(2);
    expect(el.querySelector('.state-panel[data-kind="error"]')).toBeNull();
  });
});
