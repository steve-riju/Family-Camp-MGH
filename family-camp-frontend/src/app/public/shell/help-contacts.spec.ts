import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';

import { CONTACTS, telHref } from '../core/camp-info';
import { HelpContactsComponent } from './help-contacts.component';

describe('HelpContactsComponent', () => {
  beforeEach(() => TestBed.configureTestingModule({ imports: [HelpContactsComponent, TranslateModule.forRoot()] }));

  it('makes dialable links from formatted numbers', () => {
    expect(telHref('+91 95855 33981')).toBe('tel:+919585533981');
  });

  it('lists every contact group by default and only payment contacts when asked', () => {
    const f = TestBed.createComponent(HelpContactsComponent);
    f.detectChanges();
    const links = () => Array.from((f.nativeElement as HTMLElement).querySelectorAll('a')).map((a) => a.getAttribute('href'));
    expect(links()).toContain('tel:+919443038118');
    expect(links()).toContain('mailto:' + CONTACTS.email);

    f.componentRef.setInput('only', ['payment']);
    f.detectChanges();
    expect(links()).toEqual(['tel:+918590089384', 'mailto:' + CONTACTS.email]);
  });
});
