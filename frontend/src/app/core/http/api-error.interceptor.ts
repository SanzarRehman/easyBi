import {
  HttpClient,
  HttpContext,
  HttpContextToken,
  HttpErrorResponse,
  HttpInterceptorFn,
  HttpRequest,
  HttpXsrfTokenExtractor,
} from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, catchError, from, switchMap, throwError } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { ToastService } from '../notify/toast.service';
import { ALLOW_ANONYMOUS, SILENT_ERRORS, toApiError } from './api-error';

const CSRF_RETRIED = new HttpContextToken<boolean>(() => false);
const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/**
 * Turns every HTTP failure into an ApiError carrying the ProblemDetail `detail`, and:
 * - 401: the session is gone, go to the login page (unless the request allows anonymous answers);
 * - 403 on a write without a problem body: the CSRF token was rejected (e.g. after a server restart), so fetch a
 *   fresh token and retry once;
 * - anything else: show a toast, unless the request opted out with SILENT_ERRORS.
 * A Blob error body (a failed download) is read as text first, so its ProblemDetail is not lost.
 */
export const apiErrorInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const toast = inject(ToastService);
  const router = inject(Router);
  const http = inject(HttpClient);
  const xsrf = inject(HttpXsrfTokenExtractor);

  const fail = (request: HttpRequest<unknown>, error: unknown): Observable<never> => {
    if (!(error instanceof HttpErrorResponse)) {
      return throwError(() => error);
    }
    if (error.error instanceof Blob) {
      return from(blobText(error.error)).pipe(
        switchMap((text) =>
          fail(request, new HttpErrorResponse({ error: text, headers: error.headers, status: error.status, statusText: error.statusText, url: error.url ?? undefined })),
        ),
      );
    }
    const apiError = toApiError(error);
    if (error.status === 401 && !request.context.get(ALLOW_ANONYMOUS)) {
      auth.sessionExpired(router.url);
    } else if (!request.context.get(SILENT_ERRORS)) {
      toast.error(apiError.message);
    }
    return throwError(() => apiError);
  };

  return next(req).pipe(
    catchError((error: unknown) => {
      if (isRejectedCsrf(req, error)) {
        const context = new HttpContext().set(SILENT_ERRORS, true).set(ALLOW_ANONYMOUS, true);
        return http.get('/api/auth/csrf', { context }).pipe(
          switchMap(() => {
            const token = xsrf.getToken();
            const retry = req.clone({
              context: req.context.set(CSRF_RETRIED, true),
              setHeaders: token ? { 'X-XSRF-TOKEN': token } : {},
            });
            return next(retry);
          }),
          catchError((retryError: unknown) => fail(req, retryError)),
        );
      }
      return fail(req, error);
    }),
  );
};

function isRejectedCsrf(req: HttpRequest<unknown>, error: unknown): boolean {
  if (!(error instanceof HttpErrorResponse) || error.status !== 403) {
    return false;
  }
  if (!MUTATING.has(req.method) || req.context.get(CSRF_RETRIED) || req.url.endsWith('/api/auth/csrf')) {
    return false;
  }
  const body = error.error;
  const hasDetail = typeof body === 'object' && body !== null && 'detail' in body;
  return !hasDetail;
}

/** The text of a Blob error body, or null when it cannot be read. */
async function blobText(blob: Blob): Promise<string | null> {
  try {
    return await blob.text();
  } catch {
    return null;
  }
}
