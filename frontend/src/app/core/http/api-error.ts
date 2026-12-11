import { HttpContext, HttpContextToken, HttpErrorResponse } from '@angular/common/http';
import { ApiFieldError, ProblemDetail } from '../api/models';

/**
 * Mark a request whose errors the caller shows itself (inline error state), so the global interceptor does not
 * also raise a toast. 401 handling still applies.
 */
export const SILENT_ERRORS = new HttpContextToken<boolean>(() => false);

/** Requests (like GET /api/auth/me) for which a 401 is an expected answer, not a lost session. */
export const ALLOW_ANONYMOUS = new HttpContextToken<boolean>(() => false);

export function silent(context: HttpContext = new HttpContext()): HttpContext {
  return context.set(SILENT_ERRORS, true);
}

/** Error thrown to subscribers of every API call: status plus a message that is safe to show to users. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
    readonly problem: ProblemDetail | null = null,
  ) {
    super(message);
    this.name = 'ApiError';
  }

  get isNotFound(): boolean {
    return this.status === 404;
  }

  get isForbidden(): boolean {
    return this.status === 403;
  }

  get isConflict(): boolean {
    return this.status === 409;
  }
}

const FALLBACK_BY_STATUS: Record<number, string> = {
  0: 'Cannot reach the EasyBI server. Check your connection and try again.',
  400: 'The request is not valid.',
  401: 'Your session has ended. Please sign in again.',
  403: 'You do not have permission to do this.',
  404: 'Not found.',
  409: 'This conflicts with the current state. Refresh and try again.',
  413: 'The request is too large.',
  429: 'Too many requests. Wait a moment and try again.',
  502: 'The source database could not answer.',
  503: 'EasyBI is temporarily unavailable.',
  504: 'The server took too long to answer.',
};

function isProblem(body: unknown): body is ProblemDetail {
  return typeof body === 'object' && body !== null && ('detail' in body || 'title' in body);
}

/** The user-safe message of any error: the ProblemDetail `detail`, else a generic message for the status. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    return error.message;
  }
  if (error instanceof HttpErrorResponse) {
    return toApiError(error).message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return 'Something went wrong.';
}

/**
 * The machine-readable problems of a failed query or formula request (`errors` of the problem detail). Any other
 * failure becomes one error without a path that carries the usual message.
 */
export function apiFieldErrors(error: unknown): ApiFieldError[] {
  const api = error instanceof ApiError ? error : error instanceof HttpErrorResponse ? toApiError(error) : null;
  const listed = api?.problem?.errors;
  if (api && Array.isArray(listed) && listed.length) {
    return listed.map((e) => ({
      code: e.code ?? '',
      message: e.message || api.message,
      path: e.path ?? null,
      field: e.field ?? null,
      position: typeof e.position === 'number' ? e.position : null,
      length: typeof e.length === 'number' ? e.length : null,
    }));
  }
  return [{ code: '', message: errorMessage(error), path: null, field: null, position: null, length: null }];
}

export function toApiError(response: HttpErrorResponse): ApiError {
  let body: unknown = response.error;
  if (typeof body === 'string') {
    try {
      body = JSON.parse(body);
    } catch {
      body = null;
    }
  }
  const problem = isProblem(body) ? body : null;
  const status = response.status;
  const message =
    problem?.detail?.trim() ||
    FALLBACK_BY_STATUS[status] ||
    (status >= 500 ? 'Something went wrong on the server. Try again later.' : 'The request failed.');
  return new ApiError(status, message, problem);
}
