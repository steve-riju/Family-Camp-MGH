import { Pipe, PipeTransform } from '@angular/core';
import { AbstractControl, FormGroup } from '@angular/forms';

import { ApiError } from '../../core/api/api-response';

/** Display-only conversion of backend paise to "₹1,234.50". */
export function formatPaise(paise: number | null | undefined): string {
  if (paise === null || paise === undefined) {
    return '';
  }
  return (
    '₹' +
    (paise / 100).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  );
}

@Pipe({ name: 'paise', standalone: true })
export class PaisePipe implements PipeTransform {
  transform(paise: number | null | undefined): string {
    return formatPaise(paise);
  }
}

/** Converts a rupee amount typed by the admin into integer paise for the API; null if invalid. */
export function rupeesToPaise(value: unknown): number | null {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  const n = typeof value === 'number' ? value : Number(String(value).trim());
  if (!Number.isFinite(n) || n < 0) {
    return null;
  }
  const paise = Math.round(n * 100);
  return Math.abs(n * 100 - paise) < 1e-6 ? paise : null;
}

export function paiseToRupees(paise: number): number {
  return paise / 100;
}

/** "2026-12-26T00:00:00+05:30" (IST from the API) → "2026-12-26T00:00" for a datetime-local input. */
export function istIsoToInput(iso: string | null | undefined): string {
  return iso ? iso.substring(0, 16) : '';
}

/** "2026-12-26T00:00" from the input → "2026-12-26T00:00:00" IST local date-time for the API. */
export function inputToIstLocal(value: string): string {
  return value.length === 16 ? `${value}:00` : value;
}

/** "2027-01-14T18:00:00+05:30" → "14 Jan 2027, 18:00 IST" without relying on the browser zone. */
export function formatIst(iso: string | null | undefined): string {
  if (!iso) {
    return '';
  }
  const [date, time] = iso.split('T');
  const [y, m, d] = date.split('-').map(Number);
  const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  return `${d} ${months[m - 1]} ${y}, ${time.substring(0, 5)} IST`;
}

@Pipe({ name: 'ist', standalone: true })
export class IstPipe implements PipeTransform {
  transform(iso: string | null | undefined): string {
    return formatIst(iso);
  }
}

/**
 * Puts backend field errors on matching form controls (error key "server") and returns the
 * message to show at form level.
 */
export function applyServerErrors(form: FormGroup | null, err: unknown): string {
  if (!(err instanceof ApiError)) {
    return 'Unexpected error.';
  }
  let unmatched = false;
  for (const [field, message] of Object.entries(err.fieldErrors ?? {})) {
    const control: AbstractControl | null = form?.get(field) ?? null;
    if (control) {
      control.setErrors({ ...(control.errors ?? {}), server: message });
      control.markAsTouched();
    } else {
      unmatched = true;
    }
  }
  if (Object.keys(err.fieldErrors ?? {}).length > 0 && !unmatched) {
    return err.message;
  }
  const extra = Object.entries(err.fieldErrors ?? {})
    .map(([f, m]) => `${f}: ${m}`)
    .join('; ');
  return extra ? `${err.message} ${extra}` : err.message;
}

export function serverError(control: AbstractControl | null): string | null {
  const e = control?.errors?.['server'];
  return typeof e === 'string' ? e : null;
}
