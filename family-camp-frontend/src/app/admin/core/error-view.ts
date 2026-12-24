import { ApiError } from '../../core/api/api-response';
import { StateKind } from '../../core/ui/state-panel.component';

/** What an admin load failure means for the person looking at the page (plain English, no technical detail). */
export interface ErrorView {
  kind: StateKind;
  heading: string;
  message: string;
  retryable: boolean;
}

/**
 * Turns a failed load into panel text. `what` names the data in sentence case, e.g. "Bookings".
 * Server messages are already written for people (never stack traces or SQL) and are used where they help.
 */
export function errorView(e: unknown, what: string): ErrorView {
  const heading = `${what} couldn't be loaded`;
  if (!(e instanceof ApiError)) {
    return { kind: 'error', heading, message: 'Something went wrong. Please try again.', retryable: true };
  }
  switch (e.code) {
    case 'OFFLINE':
      return {
        kind: 'offline',
        heading: "You're offline",
        message: 'Reconnect to the internet. This page will load again automatically when you are back online.',
        retryable: true,
      };
    case 'NETWORK_ERROR':
    case 'SERVICE_UNAVAILABLE':
      return {
        kind: 'error',
        heading,
        message: "The server can't be reached right now. You are still signed in; try again in a moment.",
        retryable: true,
      };
    case 'TIMEOUT':
      return { kind: 'error', heading, message: 'The server took too long to respond. Try again in a moment.', retryable: true };
    case 'RATE_LIMITED':
      return { kind: 'error', heading, message: 'Too many requests in a short time. Wait a minute, then try again.', retryable: true };
    case 'FORBIDDEN':
      return { kind: 'error', heading, message: 'Your account is not allowed to see this.', retryable: false };
    case 'NOT_FOUND':
      return { kind: 'error', heading: `${what} not found`, message: e.message, retryable: false };
    default:
      if (e.status === 401) {
        return { kind: 'error', heading, message: 'Your session has ended. Sign in again to continue.', retryable: false };
      }
      return { kind: 'error', heading, message: e.message, retryable: e.status === 0 || e.status >= 500 || e.status === 409 };
  }
}

/** Message for a failed save/action shown next to the form: says the change was not saved, plus why. */
export function actionError(e: unknown): string {
  if (!(e instanceof ApiError)) {
    return 'Your change was not saved. Please try again.';
  }
  switch (e.code) {
    case 'OFFLINE':
      return "You're offline, so nothing was saved. Reconnect and try again.";
    case 'NETWORK_ERROR':
    case 'SERVICE_UNAVAILABLE':
      return "The server couldn't be reached, so nothing was saved. Try again in a moment.";
    case 'TIMEOUT':
      return 'The server took too long to answer. The change may or may not have been saved: reload the page to check before trying again.';
    default:
      return e.message;
  }
}
