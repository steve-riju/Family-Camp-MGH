import { HttpHeaders, HttpResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { Report, ReportCatalog } from '../core/admin.models';
import { PREVIEW_ROWS, ReportsComponent } from './reports.component';

const CATALOG: ReportCatalog = {
  days: ['2027-01-15', '2027-01-16', '2027-01-17'],
  nights: ['2027-01-15', '2027-01-16'],
  reports: [
    { code: 'summary', title: 'Registration summary', group: 'People', description: 'By status.', filters: ['from', 'to', 'status'] },
    { code: 'rooms', title: 'Room occupancy', group: 'Accommodation', description: 'Rooms.', filters: ['night', 'q'] },
  ],
};

const REPORT: Report = {
  code: 'summary', title: 'Registration summary', description: 'By status.', generatedAt: '2026-12-22T10:15:00+05:30',
  filters: { Bookings: 'Registered' }, notes: ['Unpaid bookings are never counted.'],
  stats: [{ label: 'Bookings', value: 2, type: 'int' }, { label: 'Payable', value: 123450, type: 'money' }],
  sections: [{
    title: 'By booking status', note: null, truncated: false,
    columns: [
      { key: 'booking_status', label: 'Booking status', type: 'text', total: false },
      { key: 'bookings', label: 'Bookings', type: 'int', total: true },
      { key: 'payable', label: 'Payable', type: 'money', total: true },
      { key: 'date', label: 'Date', type: 'date', total: false },
    ],
    rows: Array.from({ length: PREVIEW_ROWS + 5 }, (_, i) => ['Confirmed', i, 100000, '2027-01-15']),
    totals: ['Total', 2, 123450, null],
  }],
};

function setup(code?: string) {
  const api = jasmine.createSpyObj<AdminApiService>('AdminApiService', ['getReportCatalog', 'runReport', 'exportReport']);
  api.getReportCatalog.and.returnValue(of(CATALOG));
  api.runReport.and.returnValue(of(REPORT));
  TestBed.configureTestingModule({
    imports: [ReportsComponent],
    providers: [provideNoopAnimations(), provideRouter([]), { provide: AdminApiService, useValue: api }],
  });
  const f = TestBed.createComponent(ReportsComponent);
  if (code) {
    f.componentRef.setInput('code', code);
  }
  f.detectChanges();
  return { f, api, el: f.nativeElement as HTMLElement };
}

describe('ReportsComponent', () => {
  it('lists reports by group on the index', () => {
    const { el, api } = setup();
    expect(api.runReport).not.toHaveBeenCalled();
    const groups = el.querySelectorAll('.rp-group');
    expect(groups.length).toBe(2);
    expect(groups[0].textContent).toContain('People');
    expect(groups[0].textContent).toContain('Registration summary');
    expect(el.querySelectorAll('.rp-item').length).toBe(2);
  });

  it('runs the report with its own filters, formats figures and previews long sections', () => {
    const { f, el, api } = setup('summary');
    expect(api.runReport).toHaveBeenCalledWith('summary', jasmine.objectContaining({ status: 'REGISTERED', night: '' }));
    f.detectChanges();
    expect(el.querySelectorAll('.rp-filters mat-form-field').length).toBe(3); // status, from, to
    expect(el.textContent).toContain('Generated 22 Dec 2026, 10:15 IST');
    expect(el.querySelector('.rp-kpis')?.textContent).toContain('₹1,234.50');
    const rows = el.querySelectorAll('.rp-table tbody tr');
    expect(rows.length).toBe(PREVIEW_ROWS);
    expect(rows[0].textContent).toContain('15 Jan 2027');
    expect(el.querySelector('.rp-table tfoot')?.textContent).toContain('Total');
    const more = el.querySelector<HTMLButtonElement>('.rp-more');
    expect(more?.textContent).toContain('Show all 105 rows');
    more!.click();
    f.detectChanges();
    expect(el.querySelectorAll('.rp-table tbody tr').length).toBe(PREVIEW_ROWS + 5);
  });

  it('shows the "Total" label under a date column instead of an invalid date', () => {
    const { f, api, el } = setup();
    api.runReport.and.returnValue(of({ ...REPORT, sections: [{
      title: 'By registration date (IST)', note: null, truncated: false,
      columns: [{ key: 'date', label: 'Date', type: 'date', total: false }, { key: 'bookings', label: 'Bookings', type: 'int', total: true }],
      rows: [['2026-12-26', 3]], totals: ['Total', 3],
    }] }));
    f.componentRef.setInput('code', 'summary');
    f.detectChanges();
    const foot = el.querySelector('.rp-table tfoot')!.textContent!;
    expect(foot).toContain('Total');
    expect(foot).not.toContain('NaN');
    expect(foot).not.toContain('undefined');
    expect(el.querySelector('.rp-table tbody')!.textContent).toContain('26 Dec 2026');
  });

  it('downloads the export with the current filters', () => {
    const { f, api } = setup('summary');
    api.exportReport.and.returnValue(of(new HttpResponse<Blob>({
      body: new Blob(['x']), headers: new HttpHeaders({ 'Content-Disposition': 'attachment; filename="r.csv"' }),
    })));
    spyOn(URL, 'createObjectURL').and.returnValue('blob:x');
    spyOn(URL, 'revokeObjectURL');
    spyOn(HTMLAnchorElement.prototype, 'click');
    f.componentInstance.filters.status = 'CONFIRMED';
    f.componentInstance.download('csv');
    expect(api.exportReport).toHaveBeenCalledWith('summary', jasmine.objectContaining({ status: 'CONFIRMED' }), 'csv');
  });
});
