import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { DashboardSummary } from '../core/admin.models';
import { DashboardComponent, campDay } from './dashboard.component';

function summary(overrides: Partial<DashboardSummary['exceptions']> = {}): DashboardSummary {
  return {
    generatedAt: '2026-12-22T20:30:00+05:30',
    registrations: { registrations: 2, confirmedBookings: 2, paymentReviewBookings: 0, cancelledBookings: 0,
      participants: 5, adults: 3, children: 2, unpaidCheckouts: 1 },
    attendance: [{ date: '2027-01-15', confirmed: 5, adults: 3, children: 2, underReview: 0 }],
    accommodation: [
      { night: '2027-01-15', type: 'BED', pool: 'FAMILY', total: 10, held: 1, paidUnallocated: 2, allocated: 0,
        available: 7, requestedConfirmed: 2, requestedUnderReview: 0, consistent: true },
      { night: '2027-01-15', type: 'MAT', pool: 'FEMALE', total: 0, held: 0, paidUnallocated: 0, allocated: 0,
        available: 0, requestedConfirmed: 0, requestedUnderReview: 0, consistent: true },
    ],
    money: { registrationFees: 50000, accommodationGross: 60000, accommodationSubsidy: 30000, payable: 80000,
      verifiedCollections: 80000, manualCollections: 0, refundsProcessed: 0, refundsPending: 0, netCollections: 80000,
      fullPaymentBookings: 1, subsidyWaived: 15000, giftOfferings: 25050,
      standaloneGiftCount: 2, standaloneGiftNet: 70000 },
    payments: { capturedCount: 2, failedCount: 1, inProgressCount: 0 },
    exceptions: { openPaymentReviews: 0, openNotifications: 0, criticalNotifications: 0, staleUnpaidCheckouts: 0,
      webhookFailures: 0, emailFailures: 0, emailsQueued: 2, inventoryDiscrepancies: 0, integrityIssues: 0,
      refundsPending: 0, ...overrides },
    recentNotifications: [],
  };
}

describe('DashboardComponent', () => {
  let fixture: ComponentFixture<DashboardComponent>;
  let api: jasmine.SpyObj<AdminApiService>;

  function render(data: DashboardSummary): HTMLElement {
    api.getDashboardSummary.and.returnValue(of(data));
    fixture = TestBed.createComponent(DashboardComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getDashboardSummary']);
    TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
  });

  it('shows standalone gift offerings apart from booking money (V14)', () => {
    const el = render(summary());
    const standalone = el.querySelector('[data-testid="standalone-gifts"]')!;
    expect(standalone.textContent).toContain('2 successful');
    expect(standalone.textContent).toContain('700.00');
    expect(standalone.querySelector('a')!.getAttribute('href')).toBe('/admin/gift-offerings');
    expect(el.querySelector('[data-testid="support"]')!.textContent).toContain('Gift offerings with bookings');
  });

  it('formats camp dates without a time-zone shift', () => {
    expect(campDay('2027-01-15')).toBe('Fri 15 Jan');
    expect(campDay('2027-01-17')).toBe('Sun 17 Jan');
  });

  it('shows backend figures and labels unpaid checkouts as not counted', () => {
    const el = render(summary());
    const kpis = el.querySelectorAll('.dash-kpi__value');
    expect(kpis[0].textContent?.trim()).toBe('2');
    expect(kpis[1].textContent?.trim()).toBe('5');
    expect(kpis[2].textContent).toContain('800.00');
    expect(el.textContent).toContain('Not registrations');
    expect(el.textContent).toContain('Nothing needs attention');
  });

  it('lists only non-zero exceptions, critical ones first in the list order', () => {
    const el = render(summary({ openPaymentReviews: 2, staleUnpaidCheckouts: 3 }));
    const items = Array.from(el.querySelectorAll('.dash-attention li')).map((li) => li.getAttribute('data-level'));
    expect(items).toEqual(['critical', 'info']);
    expect(el.textContent).toContain('Payments to review');
    expect(el.textContent).not.toContain('Webhook failures');
  });

  it('groups pools by night and draws no segments for a pool without capacity', () => {
    const el = render(summary());
    expect(el.querySelectorAll('.dash-night').length).toBe(1);
    const bars = el.querySelectorAll('.dash-bar');
    expect(bars[0].querySelectorAll('i').length).toBe(4);
    expect(bars[1].querySelectorAll('i').length).toBe(0);
    expect(bars[1].getAttribute('aria-label')).toBe('No capacity configured');
  });
});
