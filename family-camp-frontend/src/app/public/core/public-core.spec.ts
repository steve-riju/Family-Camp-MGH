import { ApiError } from '../../core/api/api-response';
import { maskMobile, normalizeIndianMobile } from './indian-mobile';
import { errorKey, unavailableSelections } from './public-errors';
import { formatDate, formatInr, formatIstDateTime, nextDay } from './public-format';

describe('public core helpers', () => {
  it('normalises Indian mobiles exactly like the backend', () => {
    expect(normalizeIndianMobile('98765 43210')).toBe('+919876543210');
    expect(normalizeIndianMobile('+91-98765-43210')).toBe('+919876543210');
    expect(normalizeIndianMobile('09876543210')).toBe('+919876543210');
    expect(normalizeIndianMobile('919876543210')).toBe('+919876543210');
    expect(normalizeIndianMobile('5876543210')).toBeNull();
    expect(normalizeIndianMobile('+14155550123')).toBeNull();
    expect(normalizeIndianMobile('98765')).toBeNull();
    expect(maskMobile('+919876543210')).toBe('+91 ••••••3210');
  });

  it('formats paise, explicit dates and IST times independent of the browser zone', () => {
    expect(formatInr(60000)).toBe('₹600');
    expect(formatInr(12345)).toBe('₹123.45');
    expect(formatInr(10000000)).toBe('₹1,00,000');
    expect(formatDate('2027-01-15')).toBe('15 January 2027');
    expect(formatDate('2027-01-15', 'ta')).toContain('2027');
    expect(nextDay('2027-01-16')).toBe('2027-01-17');
    expect(formatIstDateTime('2027-01-15T18:29:00Z')).toBe('15 January 2027 at 11:59 pm IST');
  });

  it('maps API errors to translation keys and reads unavailable selections', () => {
    const err = new ApiError('INVENTORY_UNAVAILABLE', 'x', 409, {
      'accommodation[2027-01-15/MAT/FEMALE]': 'UNAVAILABLE',
      other: 'ignored',
    });
    expect(errorKey(err)).toBe('errors.INVENTORY_UNAVAILABLE');
    expect(errorKey(new ApiError('SOMETHING_NEW', 'x', 400))).toBe('errors.UNKNOWN_ERROR');
    expect(errorKey(new Error('boom'))).toBe('errors.UNKNOWN_ERROR');
    expect(unavailableSelections(err)).toEqual([{ nightDate: '2027-01-15', type: 'MAT', pool: 'FEMALE' }]);
  });
});
