import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Observable, catchError, map, of, switchMap, tap, throwError } from 'rxjs';

import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../core/api/api-response';
import { AdminMe, SessionInfo } from './admin.models';

export interface ChangePasswordRequest {
  currentPassword: string;
  newPassword: string;
  confirmPassword: string;
}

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

  /**
   * Resolves the current session; emits null only when the server says there is none (401).
   * Connection problems are rethrown so they are never mistaken for "signed out".
   */
  me(): Observable<AdminMe | null> {
    return this.http.get<ApiResponse<AdminMe>>(`${this.base}/me`).pipe(
      map((r) => r.data ?? null),
      tap((me) => this._admin.set(me)),
      catchError((err: unknown) => {
        if ((err as { status?: number } | null)?.status === 401) {
          this._admin.set(null);
          return of(null);
        }
        return throwError(() => err);
      }),
    );
  }

  /** Session status without counting as activity (used on reload and before showing the warning). */
  session(): Observable<SessionInfo> {
    return this.http.get<ApiResponse<SessionInfo>>(`${this.base}/session`).pipe(
      map((r) => r.data as SessionInfo),
      tap((s) => this._admin.set(s.admin)),
    );
  }

  extend(): Observable<SessionInfo> {
    return this.http.post<ApiResponse<SessionInfo>>(`${this.base}/session/extend`, {}).pipe(
      map((r) => r.data as SessionInfo),
      tap((s) => this._admin.set(s.admin)),
    );
  }

  login(username: string, password: string): Observable<AdminMe> {
    return this.http.get<ApiResponse<unknown>>(`${this.base}/csrf`).pipe(
      switchMap(() => this.http.post<ApiResponse<AdminMe>>(`${this.base}/login`, { username, password })),
      map((r) => r.data as AdminMe),
      tap((me) => this._admin.set(me)),
    );
  }

  changePassword(body: ChangePasswordRequest): Observable<AdminMe> {
    return this.http.post<ApiResponse<AdminMe>>(`${this.base}/password`, body).pipe(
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
