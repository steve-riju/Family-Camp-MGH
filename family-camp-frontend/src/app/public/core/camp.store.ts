import { Injectable, inject, signal } from '@angular/core';
import { Observable, catchError, of, shareReplay, tap } from 'rxjs';

import { PublicApiService } from './public-api.service';
import { errorKey } from './public-errors';
import { PublicCamp } from './public.models';

/** Camp settings shared by every public page; fetched once per page load. */
@Injectable({ providedIn: 'root' })
export class CampStore {
  private readonly api = inject(PublicApiService);
  private request$: Observable<PublicCamp | null> | null = null;

  readonly camp = signal<PublicCamp | null>(null);
  readonly error = signal<string | null>(null);

  load(): Observable<PublicCamp | null> {
    if (!this.request$) {
      this.request$ = this.api.camp().pipe(
        tap((c) => this.camp.set(c)),
        tap(() => this.error.set(null)),
        catchError((e: unknown) => {
          this.error.set(errorKey(e)); // translation key
          this.request$ = null;
          return of(null);
        }),
        shareReplay(1),
      );
    }
    return this.request$;
  }
}
