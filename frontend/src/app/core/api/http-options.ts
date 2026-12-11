import { HttpContext, HttpParams } from '@angular/common/http';
import { SILENT_ERRORS } from '../http/api-error';

/**
 * Convention for API services: reads (GET) are silent, because the screen that loads them shows an inline
 * error state with a retry; writes raise a toast with the server's message. Pass `{ silent: true }` to a write
 * when the form shows its own error.
 */
export interface WriteOptions {
  silent?: boolean;
}

export function readContext(): HttpContext {
  return new HttpContext().set(SILENT_ERRORS, true);
}

export function writeContext(options?: WriteOptions): HttpContext {
  return new HttpContext().set(SILENT_ERRORS, options?.silent ?? false);
}

/** HttpParams from an object, skipping null, undefined and empty strings. */
export function params(values: Record<string, string | number | boolean | null | undefined>): HttpParams {
  let result = new HttpParams();
  for (const [key, value] of Object.entries(values)) {
    if (value !== null && value !== undefined && value !== '') {
      result = result.set(key, String(value));
    }
  }
  return result;
}
