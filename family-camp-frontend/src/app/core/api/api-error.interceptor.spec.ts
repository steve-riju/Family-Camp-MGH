import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { apiErrorInterceptor } from './api-error.interceptor';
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

  function capture(): ApiError[] {
    const errors: ApiError[] = [];
    http.get('/api/v1/x').subscribe({ error: (e) => errors.push(e) });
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

  it('maps a network failure to NETWORK_ERROR', () => {
    const errors = capture();
    backend.expectOne('/api/v1/x').error(new ProgressEvent('error'), { status: 0 });
    expect(errors[0].code).toBe('NETWORK_ERROR');
  });

  it('maps a non-envelope error body to UNKNOWN_ERROR', () => {
    const errors = capture();
    backend.expectOne('/api/v1/x').flush('<html>Bad gateway</html>', { status: 502, statusText: 'Bad Gateway' });
    expect(errors[0].code).toBe('UNKNOWN_ERROR');
    expect(errors[0].status).toBe(502);
  });
});
