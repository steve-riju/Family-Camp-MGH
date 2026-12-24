import { ApiError } from '../../core/api/api-response';
import { actionError, errorView } from './error-view';

describe('errorView / actionError', () => {
  const err = (code: string, status: number, message = 'Server says no.') => new ApiError(code, message, status);

  it('separates offline, unreachable, slow, rate-limited, forbidden and not-found loads', () => {
    expect(errorView(err('OFFLINE', 0), 'Bookings')).toEqual(jasmine.objectContaining({ kind: 'offline', retryable: true }));
    const down = errorView(err('SERVICE_UNAVAILABLE', 503), 'Bookings');
    expect(down.heading).toBe("Bookings couldn't be loaded");
    expect(down.message).toContain('still signed in');
    expect(errorView(err('TIMEOUT', 0), 'Bookings').message).toContain('too long');
    expect(errorView(err('RATE_LIMITED', 429), 'Bookings').message).toContain('Wait a minute');
    expect(errorView(err('FORBIDDEN', 403), 'Bookings').retryable).toBeFalse();
    expect(errorView(err('NOT_FOUND', 404, 'No such booking.'), 'The booking')).toEqual(
      jasmine.objectContaining({ heading: 'The booking not found', message: 'No such booking.', retryable: false }));
  });

  it('never calls a session expiry a connection problem', () => {
    const view = errorView(err('ADMIN_SESSION_EXPIRED', 401), 'Bookings');
    expect(view.message).toContain('Sign in again');
    expect(view.retryable).toBeFalse();
  });

  it('uses the server message for business answers and offers retry only for server faults', () => {
    expect(errorView(err('INTERNAL_ERROR', 500, 'Something went wrong.'), 'Reports')).toEqual(
      jasmine.objectContaining({ message: 'Something went wrong.', retryable: true }));
    expect(errorView(err('VALIDATION_ERROR', 400, 'Bad date.'), 'Reports').retryable).toBeFalse();
  });

  it('save errors say whether anything was saved; a timeout is "unknown", never "failed"', () => {
    expect(actionError(err('OFFLINE', 0))).toContain('nothing was saved');
    expect(actionError(err('NETWORK_ERROR', 0))).toContain('nothing was saved');
    const timeout = actionError(err('TIMEOUT', 0));
    expect(timeout).toContain('may or may not have been saved');
    expect(timeout).toContain('reload');
    expect(actionError(err('CONCURRENT_MODIFICATION', 409, 'Someone else changed it.'))).toBe('Someone else changed it.');
  });
});
