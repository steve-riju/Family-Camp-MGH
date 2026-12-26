import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';

import { GiftOfferingDetail, GiftOfferingPage } from '../core/admin.models';
import { GiftRefundDialogComponent } from './gift-offering-detail.component';
import { GiftOfferingsListComponent } from './gift-offerings-list.component';

/** V14 admin: standalone gift offerings list (search, filters, sort, paging) and the refund dialog. */

const PAGE: GiftOfferingPage = {
  items: [
    { id: 7, receiptNumber: 'GIFT27-7K4M9P', contributorName: null, contributorEmail: null, contributorMobile: null,
      amountPaise: 50000, refundedPaise: 0, status: 'SUCCESSFUL', paymentReference: 'pay_A',
      paidAt: '2026-12-26T18:30:00+05:30', createdAt: '2026-12-26T18:29:00+05:30' },
    { id: 8, receiptNumber: 'GIFT27-AB12CD', contributorName: 'Grace', contributorEmail: 'g@example.com',
      contributorMobile: '+919876543210', amountPaise: 20000, refundedPaise: 0, status: 'PENDING', paymentReference: null,
      paidAt: null, createdAt: '2026-12-26T19:00:00+05:30' },
  ],
  page: 0, size: 25, total: 2,
  summary: { successfulCount: 1, collectedPaise: 50000, refundedPaise: 0, netPaise: 50000 },
};

describe('V14 admin gift offerings list', () => {
  let http: HttpTestingController;
  const url = '/api/v1/admin/gift-offerings';

  function create() {
    TestBed.configureTestingModule({
      imports: [GiftOfferingsListComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]), provideNoopAnimations()],
    });
    http = TestBed.inject(HttpTestingController);
    const f = TestBed.createComponent(GiftOfferingsListComponent);
    f.detectChanges();
    return f;
  }

  it('loads the newest first and shows anonymous offerings as "Anonymous" with the backend summary', () => {
    const f = create();
    const req = http.expectOne((r) => r.url === url);
    expect(req.request.params.get('sort')).toBe('date');
    expect(req.request.params.get('direction')).toBe('desc');
    expect(req.request.params.get('page')).toBe('0');
    expect(req.request.params.get('size')).toBe('25');
    expect(req.request.params.has('q')).toBeFalse();
    req.flush({ success: true, data: PAGE });
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Anonymous');
    expect(el.textContent).toContain('GIFT27-AB12CD');
    expect(el.textContent).toContain('g@example.com');
    expect(el.querySelector('[data-testid="gift-summary"]')!.textContent).toContain('500.00');
  });

  it('sends search, status, date range, sort and direction to the backend and resets cleanly', fakeAsync(() => {
    const f = create();
    http.expectOne((r) => r.url === url).flush({ success: true, data: PAGE });
    const c = f.componentInstance.form.controls;
    c.q.setValue(' grace ');
    tick(350);
    expect(http.expectOne((r) => r.url === url).request.params.get('q')).toBe('grace');
    c.status.setValue('REFUNDED');
    expect(http.expectOne((r) => r.url === url).request.params.get('status')).toBe('REFUNDED');
    c.from.setValue('2026-12-26');
    http.expectOne((r) => r.url === url);
    c.to.setValue('2026-12-31');
    const ranged = http.expectOne((r) => r.url === url).request.params;
    expect(ranged.get('from')).toBe('2026-12-26');
    expect(ranged.get('to')).toBe('2026-12-31');
    c.sort.setValue('amount');
    expect(http.expectOne((r) => r.url === url).request.params.get('sort')).toBe('amount');
    f.componentInstance.toggleDirection();
    expect(http.expectOne((r) => r.url === url).request.params.get('direction')).toBe('asc');
    f.componentInstance.onPage({ pageIndex: 2, pageSize: 50, length: 200 });
    const paged = http.expectOne((r) => r.url === url).request.params;
    expect(paged.get('page')).toBe('2');
    expect(paged.get('size')).toBe('50');

    f.componentInstance.reset();
    const reset = http.match((r) => r.url === url);
    expect(reset.length).withContext('one request after reset, not one per field').toBe(1);
    for (const k of ['q', 'status', 'from', 'to']) {
      expect(reset[0].request.params.has(k)).withContext(k).toBeFalse();
    }
    tick(400);
    http.verify();
  }));
});

describe('V14 admin gift refund dialog', () => {
  const detail = { id: 7, version: 3, refundablePaise: 30000 } as GiftOfferingDetail;
  let close: jasmine.Spy;

  function create() {
    close = jasmine.createSpy('close');
    TestBed.configureTestingModule({
      imports: [GiftRefundDialogComponent],
      providers: [provideNoopAnimations(), { provide: MAT_DIALOG_DATA, useValue: detail },
        { provide: MatDialogRef, useValue: { close } }],
    });
    const f = TestBed.createComponent(GiftRefundDialogComponent);
    f.detectChanges();
    return f.componentInstance;
  }

  it('starts with the remaining refundable amount and sends paise, the version read and a trimmed reason', () => {
    const d = create();
    expect(d.form.controls.amount.value).toBe(300);
    d.form.patchValue({ amount: 120.5, method: 'BANK_TRANSFER', reference: '  UTR123 ', reason: ' Donor asked ' });
    d.submit();
    expect(close).toHaveBeenCalledWith({ version: 3, amountPaise: 12050, method: 'BANK_TRANSFER',
      externalReference: 'UTR123', reason: 'Donor asked' });
  });

  it('refuses a missing reason, zero, or more than the remaining amount', () => {
    const d = create();
    d.submit();
    expect(close).withContext('reason is mandatory').not.toHaveBeenCalled();
    d.form.patchValue({ reason: 'x', amount: 0 });
    d.submit();
    expect(d.amountInvalid()).toBeTrue();
    d.form.patchValue({ amount: 300.01 });
    d.submit();
    expect(d.amountInvalid()).toBeTrue();
    expect(close).not.toHaveBeenCalled();
  });
});
