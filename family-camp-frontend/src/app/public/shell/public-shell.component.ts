import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { MAT_FORM_FIELD_DEFAULT_OPTIONS } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { AppLanguage, LanguageService } from '../../core/i18n/language.service';
import { CampStore } from '../core/camp.store';
import { HelpContactsComponent } from './help-contacts.component';

@Component({
  selector: 'app-public-shell',
  standalone: true,
  // Hints grow the field instead of overlapping the next one (long Tamil hints wrap on phones).
  providers: [{ provide: MAT_FORM_FIELD_DEFAULT_OPTIONS, useValue: { appearance: 'outline', subscriptSizing: 'dynamic' } }],
  imports: [RouterOutlet, RouterLink, RouterLinkActive, MatIconModule, TranslateModule, HelpContactsComponent],
  template: `
    <a class="skip-link" href="#main">{{ 'nav.skip' | translate }}</a>
    <header class="site-header">
      <a routerLink="/" class="site-header__brand">
        <span class="site-header__mark" aria-hidden="true"></span>
        <span>{{ 'app.title' | translate }}</span>
      </a>
      <nav class="site-header__nav">
        <a routerLink="/booking/lookup" routerLinkActive="is-active" class="site-header__link">
          <mat-icon aria-hidden="true">search</mat-icon><span class="hide-narrow">{{ 'nav.lookup' | translate }}</span>
        </a>
        <button type="button" class="lang-toggle" (click)="toggleLanguage()" [attr.lang]="other()"
                [attr.aria-label]="'nav.switchLanguage' | translate">
          {{ other() === 'ta' ? 'தமிழ்' : 'English' }}
        </button>
      </nav>
    </header>
    @if (offline()) {
      <p class="site-offline" role="alert"><mat-icon aria-hidden="true">wifi_off</mat-icon> {{ 'errors.OFFLINE' | translate }}</p>
    }
    <main id="main" class="site-main">
      <router-outlet />
    </main>
    <footer class="site-footer">
      <div class="site-footer__inner">
        <app-help-contacts />
        <nav class="site-footer__legal" [attr.aria-label]="'legal.nav' | translate">
          <a routerLink="/privacy">{{ 'legal.privacyTitle' | translate }}</a>
            <a routerLink="/refund-policy">{{ 'legal.refundTitle' | translate }}</a>
        </nav>
        <div class="site-footer__bottom">
          <p>{{ 'footer.organiser' | translate }}</p>
          <a routerLink="/admin" class="footer-admin"><mat-icon aria-hidden="true">admin_panel_settings</mat-icon>{{ 'footer.admin' | translate }}</a>
        </div>
      </div>
    </footer>
  `,
})
export class PublicShellComponent implements OnInit {
  private readonly language = inject(LanguageService);
  private readonly campStore = inject(CampStore);
  private readonly destroyRef = inject(DestroyRef);

  /** Browser-reported connectivity; requests still decide (the server may be unreachable while "online"). */
  readonly offline = signal(typeof navigator !== 'undefined' && navigator.onLine === false);

  ngOnInit(): void {
    this.campStore.load().subscribe();
    const online = () => this.offline.set(false);
    const offline = () => this.offline.set(true);
    window.addEventListener('online', online);
    window.addEventListener('offline', offline);
    this.destroyRef.onDestroy(() => {
      window.removeEventListener('online', online);
      window.removeEventListener('offline', offline);
    });
  }

  other(): AppLanguage {
    return this.language.current() === 'en' ? 'ta' : 'en';
  }

  toggleLanguage(): void {
    this.language.use(this.other());
  }
}
