import { HttpClient, HttpContext, provideHttpClient, withInterceptors, withXsrfConfiguration } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { AuthService } from '../auth/auth.service';
import { ToastService } from '../notify/toast.service';
import { ALLOW_ANONYMOUS, ApiError, SILENT_ERRORS } from './api-error';
import { apiErrorInterceptor } from './api-error.interceptor';

describe('apiErrorInterceptor', () => {
  let http: HttpClient;
  let backend: HttpTestingController;
  let auth: jasmine.SpyObj<AuthService>;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    auth = jasmine.createSpyObj<AuthService>('AuthService', ['sessionExpired']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['error']);
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXsrfConfiguration({}), withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: auth },
        { provide: ToastService, useValue: toast },
        { provide: Router, useValue: { url: '/catalog/tables/7' } },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function capture(context?: HttpContext, method: 'GET' | 'POST' = 'GET') {
    const result: { error?: unknown; value?: unknown } = {};
    const call = method === 'GET' ? http.get('/api/x', { context }) : http.post('/api/x', { a: 1 }, { context });
    call.subscribe({ next: (v) => (result.value = v), error: (e) => (result.error = e) });
    return result;
  }

  it('passes successful responses through untouched', () => {
    const result = capture();
    backend.expectOne('/api/x').flush({ ok: true });
    expect(result.value).toEqual({ ok: true });
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('turns failures into ApiError and shows the detail in a toast', () => {
    const result = capture();
    backend.expectOne('/api/x').flush({ detail: 'Scan already running' }, { status: 409, statusText: 'Conflict' });
    expect(result.error).toEqual(jasmine.any(ApiError));
    expect((result.error as ApiError).message).toBe('Scan already running');
    expect(toast.error).toHaveBeenCalledOnceWith('Scan already running');
    expect(auth.sessionExpired).not.toHaveBeenCalled();
  });

  it('does not toast requests marked SILENT_ERRORS', () => {
    const result = capture(new HttpContext().set(SILENT_ERRORS, true));
    backend.expectOne('/api/x').flush({ detail: 'nope' }, { status: 500, statusText: 'Error' });
    expect((result.error as ApiError).status).toBe(500);
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('sends the user to sign in on 401, without a toast', () => {
    const result = capture();
    backend.expectOne('/api/x').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(auth.sessionExpired).toHaveBeenCalledOnceWith('/catalog/tables/7');
    expect(toast.error).not.toHaveBeenCalled();
    expect((result.error as ApiError).status).toBe(401);
  });

  it('treats 401 as a normal answer for ALLOW_ANONYMOUS requests', () => {
    capture(new HttpContext().set(ALLOW_ANONYMOUS, true).set(SILENT_ERRORS, true));
    backend.expectOne('/api/x').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect(auth.sessionExpired).not.toHaveBeenCalled();
  });

  it('refreshes the CSRF token and retries a write once when it was rejected', () => {
    const result = capture(undefined, 'POST');
    backend.expectOne((r) => r.method === 'POST' && r.url === '/api/x').flush(null, { status: 403, statusText: 'Forbidden' });
    document.cookie = 'XSRF-TOKEN=fresh-token; path=/';
    backend.expectOne('/api/auth/csrf').flush({ headerName: 'X-XSRF-TOKEN' });
    const retry = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/x');
    expect(retry.request.headers.get('X-XSRF-TOKEN')).toBe('fresh-token');
    retry.flush({ id: 5 });
    expect(result.value).toEqual({ id: 5 });
    expect(toast.error).not.toHaveBeenCalled();
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  });

  it('reports a second CSRF failure instead of looping', () => {
    const result = capture(undefined, 'POST');
    backend.expectOne((r) => r.method === 'POST').flush(null, { status: 403, statusText: 'Forbidden' });
    backend.expectOne('/api/auth/csrf').flush({});
    backend.expectOne((r) => r.method === 'POST').flush(null, { status: 403, statusText: 'Forbidden' });
    expect((result.error as ApiError).status).toBe(403);
    expect(toast.error).toHaveBeenCalledTimes(1);
  });

  it('does not retry a 403 that carries a problem detail (a real permission refusal)', () => {
    const result = capture(undefined, 'POST');
    backend
      .expectOne((r) => r.method === 'POST')
      .flush({ detail: 'You do not have permission to do this' }, { status: 403, statusText: 'Forbidden' });
    backend.expectNone('/api/auth/csrf');
    expect((result.error as ApiError).message).toBe('You do not have permission to do this');
  });

  it('does not retry GETs on 403', () => {
    capture();
    backend.expectOne('/api/x').flush(null, { status: 403, statusText: 'Forbidden' });
    backend.expectNone('/api/auth/csrf');
    expect(toast.error).toHaveBeenCalled();
  });

  it('reads the ProblemDetail of a Blob error body (a failed download)', async () => {
    const result: { error?: unknown } = {};
    const done = new Promise<void>((resolve) =>
      http.get('/api/file', { responseType: 'blob', context: new HttpContext().set(SILENT_ERRORS, true) }).subscribe({ error: (e) => ((result.error = e), resolve()) }),
    );
    const body = new Blob([JSON.stringify({ detail: 'Narrow it down, for example by schema.' })], { type: 'application/problem+json' });
    backend.expectOne('/api/file').flush(body, { status: 400, statusText: 'Bad Request' });
    await done;
    expect(result.error).toEqual(jasmine.any(ApiError));
    expect((result.error as ApiError).status).toBe(400);
    expect((result.error as ApiError).message).toBe('Narrow it down, for example by schema.');
    expect(toast.error).not.toHaveBeenCalled();
  });

  it('falls back to the status message when a Blob error body cannot be read', async () => {
    const body = new Blob(['not json']);
    spyOn(body, 'text').and.rejectWith(new Error('unreadable'));
    const result: { error?: unknown } = {};
    const done = new Promise<void>((resolve) => http.get('/api/file', { responseType: 'blob' }).subscribe({ error: (e) => ((result.error = e), resolve()) }));
    backend.expectOne('/api/file').flush(body, { status: 413, statusText: 'Payload Too Large' });
    await done;
    expect((result.error as ApiError).message).toBe('The request is too large.');
    expect(toast.error).toHaveBeenCalledWith('The request is too large.');
  });
});
