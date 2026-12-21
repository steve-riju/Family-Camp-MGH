import { DOCUMENT } from '@angular/common';
import { Injectable, inject, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';

export type AppLanguage = 'en' | 'ta';
export const SUPPORTED_LANGUAGES: readonly AppLanguage[] = ['en', 'ta'];
const STORAGE_KEY = 'fc.lang';

/**
 * Public-site language (English/Tamil). The choice persists for the browser session
 * (docs/03-UI-UX section 12). The admin portal is English-only in V1.
 */
@Injectable({ providedIn: 'root' })
export class LanguageService {
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);

  readonly current = signal<AppLanguage>('en');

  init(): void {
    this.translate.addLangs([...SUPPORTED_LANGUAGES]);
    this.translate.setDefaultLang('en');
    this.use(this.readStored() ?? 'en');
  }

  use(lang: AppLanguage): void {
    if (!SUPPORTED_LANGUAGES.includes(lang)) {
      lang = 'en';
    }
    this.translate.use(lang);
    this.current.set(lang);
    this.document.documentElement.lang = lang;
    try {
      sessionStorage.setItem(STORAGE_KEY, lang);
    } catch {
      // Storage unavailable (private mode etc.): language still applies for this page view.
    }
  }

  private readStored(): AppLanguage | null {
    try {
      const v = sessionStorage.getItem(STORAGE_KEY);
      return SUPPORTED_LANGUAGES.includes(v as AppLanguage) ? (v as AppLanguage) : null;
    } catch {
      return null;
    }
  }
}
