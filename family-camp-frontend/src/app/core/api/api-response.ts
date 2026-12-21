/**
 * Mirrors the backend response envelope (docs/10-API-SPECIFICATION.md section 1.2).
 * All money values from the API are integer paise.
 */
export interface ApiMeta {
  requestId?: string;
}

export interface ApiErrorBody {
  code: string;
  message: string;
  fieldErrors?: Record<string, string>;
}

export interface ApiResponse<T> {
  success: boolean;
  data?: T;
  error?: ApiErrorBody;
  meta?: ApiMeta;
}

/**
 * Normalised error thrown to application code for every failed API call.
 * `code` is a stable backend error code (translate by code, not by message),
 * or NETWORK_ERROR / UNKNOWN_ERROR for failures without a backend envelope.
 */
export class ApiError extends Error {
  constructor(
    readonly code: string,
    message: string,
    readonly status: number,
    readonly fieldErrors: Record<string, string> = {},
    readonly requestId?: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}
