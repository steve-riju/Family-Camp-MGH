import { Component } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

/**
 * Unknown address (QA D-13). Cloudflare Pages serves this app shell from 404.html with HTTP 404 for any path that
 * is not listed in public/_redirects, so the status is a real 404, not a soft one.
 */
@Component({
  selector: 'app-not-found',
  standalone: true,
  imports: [RouterLink, MatIconModule, TranslateModule],
  template: `
    <div class="page not-found">
      <h1 class="page-title">{{ 'notFound.title' | translate }}</h1>
      <p class="page-lead">{{ 'notFound.text' | translate }}</p>
      <p class="legal-links">
        <a routerLink="/">{{ 'notFound.home' | translate }}</a>
        <a routerLink="/booking/lookup">{{ 'nav.lookupLong' | translate }}</a>
      </p>
    </div>
  `,
})
export class NotFoundComponent {}
