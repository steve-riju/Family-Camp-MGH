import { ApplicationConfig, importProvidersFrom, provideZoneChangeDetection } from '@angular/core';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { provideAnimationsAsync } from '@angular/platform-browser/animations/async';
import { TranslateLoader, TranslateModule } from '@ngx-translate/core';
import { TranslateHttpLoader } from '@ngx-translate/http-loader';

import { routes } from './app.routes';
import { adminSessionInterceptor } from './admin/core/admin-session.interceptor';
import { apiErrorInterceptor } from './core/api/api-error.interceptor';

/** Translation files are served from public/i18n/{lang}.json. */
export function translateLoaderFactory(http: HttpClient): TranslateLoader {
  return new TranslateHttpLoader(http, './i18n/', '.json');
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(routes, withComponentInputBinding()),
    provideAnimationsAsync(),
    // Order matters: adminSessionInterceptor is outermost so it receives the ApiError produced by
    // apiErrorInterceptor. XSRF protection (XSRF-TOKEN cookie -> X-XSRF-TOKEN header) is on by default.
    provideHttpClient(withInterceptors([adminSessionInterceptor, apiErrorInterceptor])),
    importProvidersFrom(
      TranslateModule.forRoot({
        defaultLanguage: 'en',
        loader: { provide: TranslateLoader, useFactory: translateLoaderFactory, deps: [HttpClient] },
      }),
    ),
  ],
};
