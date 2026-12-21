import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, map, of, switchMap, tap } from 'rxjs';

import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../core/api/api-response';
import { AdminMe } from './admin.models';

/**
 * Admin session (A10): server-side session cookie + CSRF. Angular's HttpClient sends the
 * XSRF-TOKEN cookie back as X-XSRF-TOKEN automatically; we only make sure the cookie exists
 * before login. No credentials or tokens are stored in the browser by this code.
 */
@Injectable({ providedIn: 'root' })
export class AdminAuthService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/admin/auth`;

  private readonly _admin = signal<AdminMe | null>(null);
  readonly admin = this._admin.asReadonly();
  readonly isAuthenticated = computed(() => this._admin() !== null);

  /** Resolves the current session; emits null when not signed in. */
  me(): Observable<AdminMe | null> {
    return this.http.get<ApiResponse<AdminMe>>(`${this.base}/me`).pipe(
      map((r) => r.data ?? null),
      tap((me) => this._admin.set(me)),
      catchError(() => {
        this._admin.set(null);
        return of(null);
      }),
    );
  }

  login(username: string, password: string): Observable<AdminMe> {
    return this.http.get<ApiResponse<unknown>>(`${this.base}/csrf`).pipe(
      switchMap(() => this.http.post<ApiResponse<AdminMe>>(`${this.base}/login`, { username, password })),
      map((r) => r.data as AdminMe),
      tap((me) => this._admin.set(me)),
    );
  }

  logout(): Observable<void> {
    return this.http.post<ApiResponse<void>>(`${this.base}/logout`, {}).pipe(
      map(() => undefined),
      catchError(() => of(undefined)),
      tap(() => this._admin.set(null)),
    );
  }

  /** Called when the server reports the session has ended. */
  clear(): void {
    this._admin.set(null);
  }
}
