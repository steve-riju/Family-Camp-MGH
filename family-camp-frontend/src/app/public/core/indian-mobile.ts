import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

/**
 * Same rule as the backend (approved decision 28): Indian mobiles only, 10 digits starting 6–9;
 * accepts +91 / 91 / 0 prefixes and spaces, dashes, dots or brackets. Returns "+91XXXXXXXXXX" or null.
 */
export function normalizeIndianMobile(value: string | null | undefined): string | null {
  if (!value) {
    return null;
  }
  let digits = value.trim().replace(/[\s\-().]/g, '');
  if (digits.startsWith('+')) {
    if (!digits.startsWith('+91')) {
      return null;
    }
    digits = digits.slice(3);
  } else if (digits.length === 12 && digits.startsWith('91')) {
    digits = digits.slice(2);
  } else if (digits.length === 11 && digits.startsWith('0')) {
    digits = digits.slice(1);
  }
  return /^[6-9][0-9]{9}$/.test(digits) ? '+91' + digits : null;
}

/** "+91 ••••••3210" — shown after lookup instead of the full number. */
export function maskMobile(normalized: string): string {
  return '+91 ••••••' + normalized.slice(-4);
}

export const indianMobileValidator: ValidatorFn = (control: AbstractControl): ValidationErrors | null => {
  const v = (control.value ?? '').toString().trim();
  return v === '' || normalizeIndianMobile(v) ? null : { indianMobile: true };
};
