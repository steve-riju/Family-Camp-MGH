import { ApiError } from '../../core/api/api-response';

const KNOWN = new Set([
  'VALIDATION_ERROR', 'MOBILE_MISMATCH', 'NOT_FOUND', 'REGISTRATION_CLOSED', 'INVENTORY_UNAVAILABLE', 'HOLD_EXPIRED',
  'PAYMENT_ALREADY_PROCESSED', 'PAYMENT_AMOUNT_MISMATCH', 'RATE_LIMITED', 'PAYMENT_PROVIDER_UNAVAILABLE',
  'DATA_CONFLICT', 'NETWORK_ERROR', 'INTERNAL_ERROR', 'OFFLINE', 'TIMEOUT', 'SERVICE_UNAVAILABLE', 'FORBIDDEN',
]);

/** Translation key for an API failure (translate by code, never by the English server message). */
export function errorKey(err: unknown): string {
  const code = err instanceof ApiError ? err.code : 'UNKNOWN_ERROR';
  return 'errors.' + (KNOWN.has(code) ? code : 'UNKNOWN_ERROR');
}

/** Night/type/pool entries named by INVENTORY_UNAVAILABLE fieldErrors: "accommodation[2027-01-15/BED/FAMILY]". */
export function unavailableSelections(err: unknown): { nightDate: string; type: string; pool: string }[] {
  if (!(err instanceof ApiError)) {
    return [];
  }
  return Object.keys(err.fieldErrors)
    .map((k) => /^accommodation\[(\d{4}-\d{2}-\d{2})\/(BED|MAT)\/(FAMILY|MALE|FEMALE)\]$/.exec(k))
    .filter((m): m is RegExpExecArray => m !== null)
    .map((m) => ({ nightDate: m[1], type: m[2], pool: m[3] }));
}
