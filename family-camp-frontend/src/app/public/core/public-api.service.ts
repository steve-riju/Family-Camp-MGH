import { HttpClient, HttpContext, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { RETRY_SAFE } from '../../core/api/api-error.interceptor';
import { ApiResponse } from '../../core/api/api-response';
import {
  BookingRequest,
  Checkout,
  LookupBooking,
  PoolAvailability,
  PublicCamp,
  PublicPricing,
  Quote,
  Verification,
  VerifyRequest,
} from './public.models';

/** Public, unauthenticated endpoints (docs/10 §3). Errors arrive as ApiError via apiErrorInterceptor. */
@Injectable({ providedIn: 'root' })
export class PublicApiService {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/v1/public';
  /** Reference data only: retried automatically if the server could not be reached. Never bookings or payments. */
  private readonly safeRead = { context: new HttpContext().set(RETRY_SAFE, true) };

  camp(): Observable<PublicCamp> {
    return this.http.get<ApiResponse<PublicCamp>>(`${this.base}/camp`, this.safeRead).pipe(map(unwrap));
  }

  pricing(): Observable<PublicPricing> {
    return this.http.get<ApiResponse<PublicPricing>>(`${this.base}/pricing`, this.safeRead).pipe(map(unwrap));
  }

  availability(): Observable<PoolAvailability[]> {
    return this.http.get<ApiResponse<PoolAvailability[]>>(`${this.base}/availability`, this.safeRead).pipe(map(unwrap));
  }

  quote(req: BookingRequest): Observable<Quote> {
    return this.http.post<ApiResponse<Quote>>(`${this.base}/booking-quotes`, req).pipe(map(unwrap));
  }

  /** The same key + same body returns the same booking (safe to retry after a network error). */
  createBooking(req: BookingRequest, idempotencyKey: string): Observable<Checkout> {
    return this.http
      .post<ApiResponse<Checkout>>(`${this.base}/bookings`, req, {
        headers: new HttpHeaders({ 'Idempotency-Key': idempotencyKey }),
      })
      .pipe(map(unwrap));
  }

  retryPayment(reference: string, mobile: string): Observable<Checkout> {
    return this.http
      .post<ApiResponse<Checkout>>(`${this.base}/bookings/${encodeURIComponent(reference)}/payment-attempts`, { mobile })
      .pipe(map(unwrap));
  }

  verify(req: VerifyRequest): Observable<Verification> {
    return this.http.post<ApiResponse<Verification>>(`${this.base}/payments/razorpay/verify`, req).pipe(map(unwrap));
  }

  lookup(mobile: string): Observable<LookupBooking[]> {
    return this.http
      .post<ApiResponse<{ bookings: LookupBooking[] }>>(`${this.base}/bookings/lookup`, { mobile })
      .pipe(map((r) => unwrap(r).bookings));
  }
}

function unwrap<T>(r: ApiResponse<T>): T {
  return r.data as T;
}
