import { Pipe, PipeTransform, inject } from '@angular/core';

import { AppLanguage, LanguageService } from '../../core/i18n/language.service';

const LOCALES: Record<AppLanguage, string> = { en: 'en-IN', ta: 'ta-IN' };
const IST = 'Asia/Kolkata';

/** "₹1,234" (or "₹1,234.50") from backend paise. Display only. */
export function formatInr(paise: number | null | undefined, lang: AppLanguage = 'en'): string {
  if (paise === null || paise === undefined) {
    return '';
  }
  const whole = paise % 100 === 0;
  return new Intl.NumberFormat(LOCALES[lang], {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: whole ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(paise / 100);
}

/** Explicit calendar date ("15 January 2027") from an ISO date; no time-zone shift. */
export function formatDate(isoDate: string | null | undefined, lang: AppLanguage = 'en'): string {
  if (!isoDate) {
    return '';
  }
  const [y, m, d] = isoDate.slice(0, 10).split('-').map(Number);
  return new Intl.DateTimeFormat(LOCALES[lang], { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' })
    .format(new Date(Date.UTC(y, m - 1, d)));
}

/** "15 January" (no year). */
export function formatDayMonth(isoDate: string, lang: AppLanguage = 'en'): string {
  const [y, m, d] = isoDate.slice(0, 10).split('-').map(Number);
  return new Intl.DateTimeFormat(LOCALES[lang], { day: 'numeric', month: 'long', timeZone: 'UTC' })
    .format(new Date(Date.UTC(y, m - 1, d)));
}

/** The morning after a night: "2027-01-15" → "2027-01-16". */
export function nextDay(isoDate: string): string {
  const [y, m, d] = isoDate.slice(0, 10).split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + 1)).toISOString().slice(0, 10);
}

/** Date and time in India Standard Time, regardless of the browser's zone. */
export function formatIstDateTime(iso: string | null | undefined, lang: AppLanguage = 'en'): string {
  if (!iso) {
    return '';
  }
  return new Intl.DateTimeFormat(LOCALES[lang], {
    day: 'numeric', month: 'long', year: 'numeric', hour: 'numeric', minute: '2-digit', timeZone: IST,
  }).format(new Date(iso)) + ' IST';
}

@Pipe({ name: 'inr', standalone: true, pure: false })
export class InrPipe implements PipeTransform {
  private readonly language = inject(LanguageService);
  transform(paise: number | null | undefined): string {
    return formatInr(paise, this.language.current());
  }
}

@Pipe({ name: 'campDate', standalone: true, pure: false })
export class CampDatePipe implements PipeTransform {
  private readonly language = inject(LanguageService);
  transform(isoDate: string | null | undefined, style: 'full' | 'dayMonth' = 'full'): string {
    if (!isoDate) {
      return '';
    }
    return style === 'dayMonth' ? formatDayMonth(isoDate, this.language.current()) : formatDate(isoDate, this.language.current());
  }
}

@Pipe({ name: 'istDateTime', standalone: true, pure: false })
export class IstDateTimePipe implements PipeTransform {
  private readonly language = inject(LanguageService);
  transform(iso: string | null | undefined): string {
    return formatIstDateTime(iso, this.language.current());
  }
}
