import { HttpClient, HttpContext, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';

import { REQUEST_TIMEOUT_MS, RETRY_SAFE, apiErrorInterceptor, isConnectionError } from './api-error.interceptor';
import { ApiError } from './api-response';

describe('apiErrorInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withInterceptors([apiErrorInterceptor])), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function capture(method: 'GET' | 'POST' = 'GET', safe = false): ApiError[] {
    const errors: ApiError[] = [];
    const context = new HttpContext().set(RETRY_SAFE, safe);
    const obs = method === 'GET' ? http.get('/api/v1/x', { context }) : http.post('/api/v1/x', {}, { context });
    obs.subscribe({ error: (e) => errors.push(e) });
    return errors;
  }

  it('maps a backend error envelope to ApiError with code, field errors and request id', () => {
    const errors = capture();
    backend.expectOne('/api/v1/x').flush(
      {
        success: false,
        error: { code: 'VALIDATION_ERROR', message: 'Fix fields', fieldErrors: { age: 'Age must be zero or greater.' } },
        meta: { requestId: 'req_1' },
      },
      { status: 400, statusText: 'Bad Request' },
    );
    expect(errors[0]).toEqual(jasmine.any(ApiError));
    expect(errors[0].code).toBe('VALIDATION_ERROR');
    expect(errors[0].status).toBe(400);
    expect(errors[0].fieldErrors['age']).toBe('Age must be zero or greater.');
    expect(errors[0].requestId).toBe('req_1');
  });

  it('server unreachable (no response) → NETWORK_ERROR with a clear message', () => {
    const errors = capture();
    backend.expectOne('/api/v1/x').error(new ProgressEvent('error'), { status: 0 });
    expect(errors[0].code).toBe('NETWORK_ERROR');
    expect(errors[0].message).toContain('unable to connect to the booking server');
    expect(isConnectionError(errors[0])).toBeTrue();
  });

  it('browser offline → OFFLINE at once, without sending anything (nothing saved, nothing paid)', () => {
    spyOnProperty(navigator, 'onLine').and.returnValue(false);
    const errors = capture('POST');
    backend.expectNone('/api/v1/x');
    expect(errors[0].code).toBe('OFFLINE');
    expect(isConnectionError(errors[0])).toBeTrue();
  });

  it('connection lost while the request was in flight → OFFLINE', () => {
    const errors = capture();
    const onLine = spyOnProperty(navigator, 'onLine').and.returnValue(false);
    backend.expectOne('/api/v1/x').error(new ProgressEvent('error'), { status: 0 });
    expect(errors[0].code).toBe('OFFLINE');
    onLine.and.returnValue(true);
  });

  it('proxy answers without the envelope keep their meaning (400, 401, 409), never "server unavailable"', () => {
    const codes: string[] = [];
    for (const status of [400, 401, 409]) {
      const errors = capture();
      backend.expectOne('/api/v1/x').flush('plain', { status, statusText: 'x' });
      codes.push(errors[0].code);
      expect(isConnectionError(errors[0])).toBeFalse();
    }
    expect(codes).toEqual(['VALIDATION_ERROR', 'UNAUTHENTICATED', 'DATA_CONFLICT']);
  });

  it('gateway error without the backend envelope → SERVICE_UNAVAILABLE', () => {
    const errors = capture();
    backend.expectOne('/api/v1/x').flush('<html>Bad gateway</html>', { status: 502, statusText: 'Bad Gateway' });
    expect(errors[0].code).toBe('SERVICE_UNAVAILABLE');
    expect(errors[0].status).toBe(502);
  });

  it('keeps the backend code for enveloped 5xx (e.g. payment provider down) and 500', () => {
    let errors = capture();
    backend.expectOne('/api/v1/x').flush({ success: false, error: { code: 'INTERNAL_ERROR', message: 'x' } }, { status: 500, statusText: 'E' });
    expect(errors[0].code).toBe('INTERNAL_ERROR');
    errors = capture();
    backend.expectOne('/api/v1/x').flush({ success: false, error: { code: 'PAYMENT_PROVIDER_UNAVAILABLE', message: 'x' } }, { status: 502, statusText: 'E' });
    expect(errors[0].code).toBe('PAYMENT_PROVIDER_UNAVAILABLE');
  });

  it('maps plain 404 / 429 / 403 by status', () => {
    for (const [status, code] of [[404, 'NOT_FOUND'], [429, 'RATE_LIMITED'], [403, 'FORBIDDEN']] as const) {
      const errors = capture();
      backend.expectOne('/api/v1/x').flush('', { status, statusText: 'x' });
      expect(errors[0].code).toBe(code);
    }
  });

  it('times out a request that gets no answer → TIMEOUT', fakeAsync(() => {
    const errors = capture('POST');
    backend.expectOne('/api/v1/x');
    tick(REQUEST_TIMEOUT_MS + 1);
    expect(errors[0].code).toBe('TIMEOUT');
  }));

  it('retries a safe read when the server could not be reached, then succeeds', fakeAsync(() => {
    let data: unknown;
    http.get('/api/v1/x', { context: new HttpContext().set(RETRY_SAFE, true) }).subscribe((d) => (data = d));
    backend.expectOne('/api/v1/x').error(new ProgressEvent('error'), { status: 0 });
    tick(1000);
    backend.expectOne('/api/v1/x').flush({ ok: true });
    expect(data).toEqual({ ok: true });
  }));

  it('never retries POSTs or business errors', fakeAsync(() => {
    const posted = capture('POST', true);
    backend.expectOne('/api/v1/x').error(new ProgressEvent('error'), { status: 0 });
    tick(5000);
    backend.expectNone('/api/v1/x');
    expect(posted[0].code).toBe('NETWORK_ERROR');

    const read = capture('GET', true);
    backend.expectOne('/api/v1/x').flush({ success: false, error: { code: 'NOT_FOUND', message: 'x' } }, { status: 404, statusText: 'x' });
    tick(5000);
    backend.expectNone('/api/v1/x');
    expect(read[0].code).toBe('NOT_FOUND');
  }));
});
