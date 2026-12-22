import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { LookupComponent } from './lookup.component';

describe('LookupComponent', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [LookupComponent, TranslateModule.forRoot()],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(), provideRouter([])],
    });
  });

  it('clicking Find searches and shows the empty state', () => {
    const fixture = TestBed.createComponent(LookupComponent);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const input = el.querySelector('input') as HTMLInputElement;
    input.value = '98765 43210';
    input.dispatchEvent(new Event('input'));
    (el.querySelector('button[type=submit]') as HTMLButtonElement).click();
    fixture.detectChanges();

    const req = TestBed.inject(HttpTestingController).expectOne('/api/v1/public/bookings/lookup');
    expect(req.request.body).toEqual(jasmine.objectContaining({ mobile: '+919876543210' }));
    req.flush({ success: true, data: { bookings: [] } });
    fixture.detectChanges();

    expect(el.textContent).toContain('lookup.noMatch');
    expect(input.value).toBe('');
    expect(el.querySelector('mat-error')).toBeNull();
  });
});
