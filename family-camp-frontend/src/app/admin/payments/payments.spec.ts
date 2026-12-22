import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { NotificationPage, ReviewDetail, ReviewPage } from '../core/admin.models';
import { NotificationCountsService } from '../core/notification-counts.service';
import { nowIstInput } from '../core/labels';
import { NotificationsComponent } from '../notifications/notifications.component';
import { ReviewDetailComponent } from './review-detail.component';
import { ReviewQueueComponent } from './review-queue.component';

const LATE: ReviewDetail = {
  id: 7, reason: 'LATE_PAYMENT_NO_INVENTORY', status: 'OPEN', resolution: null, resolutionNote: null, resolvedBy: null,
  createdAt: '2026-12-22T10:00:00+05:30', resolvedAt: null, version: 3,
  booking: { reference: 'FC27-ABC234', bookingStatus: 'PAYMENT_REVIEW', paymentStatus: 'PAID', leadName: 'Anita Paul',
    participants: 2, payablePaise: 60000, createdAt: '2026-12-22T09:50:00+05:30', confirmedAt: null },
  payment: { providerPaymentId: 'pay_1', providerOrderId: 'order_1', status: 'CAPTURED', amountPaise: 60000, currency: 'INR',
    method: 'upi', verifiedVia: 'WEBHOOK', applicationResult: 'PAYMENT_REVIEW', orderAmountPaise: 60000, orderCurrency: 'INR',
    capturedAt: '2026-12-22T10:00:00+05:30' },
  accommodation: [
    { night: '2027-01-15', accommodationType: 'BED', pool: 'FAMILY', needed: 1, available: 3, sufficient: true },
    { night: '2027-01-16', accommodationType: 'BED', pool: 'FAMILY', needed: 1, available: 0, sufficient: false },
  ],
  accommodationAvailable: false, accommodationNetPaise: 40000, maxRefundPaise: 60000,
  allowedResolutions: ['ACCOMMODATION_PROVIDED', 'CONFIRMED_WITHOUT_ACCOMMODATION', 'REFUND_RECORDED'],
  refunds: [], money: { captured: 60000, manualCollected: 0, refunded: 0, balance: 0 },
};

describe('ReviewDetailComponent', () => {
  let api: jasmine.SpyObj<AdminApiService>;

  function setup() {
    api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getReview', 'resolveReview', 'markRefundProcessed']);
    api.getReview.and.returnValue(of(LATE));
    api.resolveReview.and.returnValue(of({ ...LATE, status: 'RESOLVED', allowedResolutions: [] }));
    TestBed.configureTestingModule({
      imports: [ReviewDetailComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(ReviewDetailComponent);
    f.componentRef.setInput('id', '7');
    f.detectChanges();
    return f;
  }

  it('shows live availability and disables providing accommodation when a night is full', () => {
    const f = setup();
    const el = f.nativeElement as HTMLElement;
    expect(api.getReview).toHaveBeenCalledWith(7);
    expect(el.textContent).toContain('needs 1, 0 free');
    expect(el.textContent).toContain('Not possible now');
    const radios = Array.from(el.querySelectorAll('mat-radio-button input')) as HTMLInputElement[];
    expect(radios.length).toBe(3);
    expect(radios[0].disabled).toBeTrue();
    expect(el.textContent).not.toContain('No action needed'); // not allowed for this case
  });

  it('records a refund with the version it loaded, in paise, and a mandatory note', () => {
    const f = setup();
    const c = f.componentInstance;
    c.form.controls.resolution.setValue('REFUND_RECORDED');
    f.detectChanges();
    expect(c.refundShown()).toBeTrue();
    expect(c.form.controls.amount.value).toBe('600.00');
    c.form.patchValue({ refundStatus: 'PROCESSED', processedAt: '2026-12-22T11:00', reference: ' rfnd_9 ' });
    expect(c.form.valid).toBeFalse(); // note missing
    c.form.controls.note.setValue(' Family cancelled ');
    c.resolve(LATE);
    expect(api.resolveReview).toHaveBeenCalledWith(7, {
      resolution: 'REFUND_RECORDED', note: 'Family cancelled', version: 3,
      refund: { amountPaise: 60000, method: 'RAZORPAY_DASHBOARD', reference: 'rfnd_9', status: 'PROCESSED',
        processedAt: '2026-12-22T11:00:00' },
    });
  });

  it('confirms without accommodation and leaves the refund to be recorded later by default', () => {
    const f = setup();
    const c = f.componentInstance;
    c.form.patchValue({ resolution: 'CONFIRMED_WITHOUT_ACCOMMODATION', note: 'Staying with relatives' });
    f.detectChanges();
    expect((f.nativeElement as HTMLElement).textContent).toContain('₹400.00');
    expect(c.refundShown()).toBeFalse();
    c.resolve(LATE);
    expect(api.resolveReview.calls.mostRecent().args[1].refund).toBeNull();
  });
});

describe('ReviewQueueComponent', () => {
  it('loads open cases first and shows booking, reason and amount', () => {
    const page: ReviewPage = { total: 1, page: 0, size: 25, openCount: 1, items: [{
      id: 7, reason: 'DUPLICATE_PAYMENT', status: 'OPEN', resolution: null, bookingReference: 'FC27-ABC234',
      bookingStatus: 'CONFIRMED', leadName: 'Anita Paul', amountPaise: 60000, currency: 'INR', providerPaymentId: 'pay_2',
      createdAt: '2026-12-22T10:00:00+05:30', resolvedAt: null }] };
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getReviews']);
    api.getReviews.and.returnValue(of(page));
    TestBed.configureTestingModule({
      imports: [ReviewQueueComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(ReviewQueueComponent);
    f.detectChanges();
    expect(api.getReviews).toHaveBeenCalledWith('OPEN', '', 0, 25);
    const text = (f.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Duplicate payment');
    expect(text).toContain('FC27-ABC234');
    expect(text).toContain('₹600.00');
    expect(text).toContain('Open (1)');
  });
});

describe('NotificationsComponent', () => {
  it('marks read/unread and hides resolve while the linked review case is open', () => {
    const page: NotificationPage = { total: 2, page: 0, size: 25, unread: 1, items: [
      { id: 1, type: 'UNMATCHED_PAYMENT', severity: 'CRITICAL', title: 'Payment for an unknown order', message: 'Check Razorpay.',
        bookingReference: null, relatedEntityType: 'razorpay_payment', relatedEntityId: 'pay_X', reviewCaseId: null,
        reviewCaseOpen: false, status: 'OPEN', read: false, createdAt: '2026-12-22T10:00:00+05:30', acknowledgedAt: null, resolvedAt: null },
      { id: 2, type: 'LATE_PAYMENT_REVIEW', severity: 'WARNING', title: 'Late payment needs review', message: 'Awaits review.',
        bookingReference: 'FC27-ABC234', relatedEntityType: 'payment_transaction', relatedEntityId: '5', reviewCaseId: 7,
        reviewCaseOpen: true, status: 'ACKNOWLEDGED', read: true, createdAt: '2026-12-22T09:00:00+05:30', acknowledgedAt: null, resolvedAt: null },
    ] };
    const api = jasmine.createSpyObj<AdminApiService>('AdminApiService',
      ['getNotifications', 'markNotification', 'getNotificationCounts', 'markAllNotificationsRead', 'resolveNotification']);
    api.getNotifications.and.returnValue(of(page));
    api.markNotification.and.returnValue(of({ unread: 0, openReviews: 1 }));
    api.getNotificationCounts.and.returnValue(of({ unread: 1, openReviews: 1 }));
    TestBed.configureTestingModule({
      imports: [NotificationsComponent],
      providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
    });
    const f = TestBed.createComponent(NotificationsComponent);
    f.detectChanges();
    const items = (f.nativeElement as HTMLElement).querySelectorAll('.nt-item');
    expect(items.length).toBe(2);
    expect(items[0].classList).toContain('nt-item--unread');
    expect(items[0].textContent).toContain('Resolve');
    expect(items[1].textContent).toContain('Open review case');
    expect(items[1].textContent).not.toContain('Resolve');

    f.componentInstance.toggleRead(page.items[0]);
    expect(api.markNotification).toHaveBeenCalledWith(1, true);
    expect(TestBed.inject(NotificationCountsService).counts().unread).toBe(1);
  });
});

describe('nowIstInput', () => {
  it('formats the IST wall clock independent of the browser zone', () => {
    expect(nowIstInput(new Date('2026-12-22T20:15:00Z'))).toBe('2026-12-23T01:45');
  });
});
