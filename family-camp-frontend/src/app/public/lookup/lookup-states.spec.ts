import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { apiErrorInterceptor } from '../../core/api/api-error.interceptor';
import { LookupComponent } from './lookup.component';

describe('LookupComponent – feedback states', () => {
  function setup() {
    TestBed.configureTestingModule({
      imports: [LookupComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting(),
        provideNoopAnimations(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(LookupComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const input = el.querySelector('input') as HTMLInputElement;
    input.value = '98765 43210';
    input.dispatchEvent(new Event('input'));
    return { fixture, el, http: TestBed.inject(HttpTestingController) };
  }

  it('shows "Searching…" at once, sends one request for a double tap, and a no-results panel', () => {
    const { fixture, el, http } = setup();
    const submit = el.querySelector('button[type=submit]') as HTMLButtonElement;
    submit.click();
    fixture.detectChanges();
    submit.click();
    fixture.detectChanges();
    expect(submit.disabled).toBeTrue();
    expect(submit.textContent).toContain('state.searching');
    const req = http.expectOne('/api/v1/public/bookings/lookup');
    req.flush({ success: true, data: { bookings: [] } });
    fixture.detectChanges();
    expect(el.querySelector('.state-panel[data-kind="no-results"]')).not.toBeNull();
    expect(submit.disabled).toBeFalse();
  });

  it('a connection failure keeps the number, explains the problem and offers a retry', () => {
    const { fixture, el, http } = setup();
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    http.expectOne('/api/v1/public/bookings/lookup').error(new ProgressEvent('error'), { status: 0 });
    fixture.detectChanges();
    const panel = el.querySelector('.state-panel[data-kind="error"]')!;
    expect(panel.textContent).toContain('state.searchFailedTitle');
    expect(panel.textContent).toContain('errors.NETWORK_ERROR');
    (Array.from(panel.querySelectorAll('button')).find((b) => b.textContent?.includes('errors.retry')) as HTMLButtonElement).click();
    const retry = http.expectOne('/api/v1/public/bookings/lookup');
    expect(retry.request.body).toEqual(jasmine.objectContaining({ mobile: '+919876543210' }));
  });

  it('a rate-limit answer is explained without a retry button (the person has to wait)', () => {
    const { fixture, el, http } = setup();
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    http.expectOne('/api/v1/public/bookings/lookup').flush(
      { success: false, error: { code: 'RATE_LIMITED', message: 'Too many' } }, { status: 429, statusText: 'Too Many Requests' });
    fixture.detectChanges();
    const panel = el.querySelector('.state-panel')!;
    expect(panel.textContent).toContain('errors.RATE_LIMITED');
    expect(panel.querySelector('button')).toBeNull();
  });
});
