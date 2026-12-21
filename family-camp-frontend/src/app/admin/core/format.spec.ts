import { FormControl, FormGroup } from '@angular/forms';

import { ApiError } from '../../core/api/api-response';
import { applyServerErrors, formatIst, formatPaise, inputToIstLocal, istIsoToInput, rupeesToPaise } from './format';

describe('admin format helpers', () => {
  it('converts rupees to integer paise and rejects invalid input', () => {
    expect(rupeesToPaise('200')).toBe(20000);
    expect(rupeesToPaise('150.5')).toBe(15050);
    expect(rupeesToPaise(0)).toBe(0);
    expect(rupeesToPaise('0.10')).toBe(10);
    expect(rupeesToPaise('1.234')).toBeNull();
    expect(rupeesToPaise('-1')).toBeNull();
    expect(rupeesToPaise('abc')).toBeNull();
    expect(rupeesToPaise('')).toBeNull();
  });

  it('formats paise for display in Indian grouping', () => {
    expect(formatPaise(20000)).toBe('₹200.00');
    expect(formatPaise(12345678)).toBe('₹1,23,456.78');
    expect(formatPaise(null)).toBe('');
  });

  it('round-trips IST times without using the browser time zone', () => {
    expect(istIsoToInput('2026-12-26T00:00:00+05:30')).toBe('2026-12-26T00:00');
    expect(inputToIstLocal('2027-01-14T18:00')).toBe('2027-01-14T18:00:00');
    expect(formatIst('2027-01-16T00:00:00+05:30')).toBe('16 Jan 2027, 00:00 IST');
  });

  it('maps server field errors onto form controls', () => {
    const form = new FormGroup({ name: new FormControl('x') });
    const msg = applyServerErrors(
      form,
      new ApiError('VALIDATION_ERROR', 'Please correct the highlighted fields.', 400, { name: 'already exists' }),
    );
    expect(form.controls.name.errors?.['server']).toBe('already exists');
    expect(msg).toBe('Please correct the highlighted fields.');
  });

  it('includes unmatched field errors in the message', () => {
    const msg = applyServerErrors(null, new ApiError('VALIDATION_ERROR', 'Fix.', 400, { other: 'bad' }));
    expect(msg).toBe('Fix. other: bad');
  });
});
