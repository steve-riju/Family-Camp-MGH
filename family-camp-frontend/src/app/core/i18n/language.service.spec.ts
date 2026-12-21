import { TestBed } from '@angular/core/testing';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { AppLanguage, LanguageService } from './language.service';

describe('LanguageService', () => {
  let service: LanguageService;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({ imports: [TranslateModule.forRoot()] });
    service = TestBed.inject(LanguageService);
  });

  it('defaults to English', () => {
    service.init();
    expect(service.current()).toBe('en');
    expect(document.documentElement.lang).toBe('en');
  });

  it('switches to Tamil and persists the choice for the session', () => {
    service.init();
    service.use('ta');
    expect(service.current()).toBe('ta');
    expect(TestBed.inject(TranslateService).currentLang).toBe('ta');
    expect(document.documentElement.lang).toBe('ta');
    expect(sessionStorage.getItem('fc.lang')).toBe('ta');
  });

  it('restores a stored language on init', () => {
    sessionStorage.setItem('fc.lang', 'ta');
    service.init();
    expect(service.current()).toBe('ta');
  });

  it('ignores unsupported stored or requested languages', () => {
    sessionStorage.setItem('fc.lang', 'fr');
    service.init();
    expect(service.current()).toBe('en');
    service.use('fr' as AppLanguage);
    expect(service.current()).toBe('en');
  });
});
