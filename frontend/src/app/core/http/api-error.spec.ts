import { HttpErrorResponse } from '@angular/common/http';
import { ApiError, apiFieldErrors, errorMessage, toApiError } from './api-error';

describe('api-error', () => {
  it('uses the ProblemDetail detail as the message', () => {
    const error = toApiError(
      new HttpErrorResponse({ status: 409, error: { status: 409, detail: 'Users are managed in Keycloak' } }),
    );
    expect(error).toEqual(jasmine.any(ApiError));
    expect(error.status).toBe(409);
    expect(error.message).toBe('Users are managed in Keycloak');
    expect(error.isConflict).toBeTrue();
    expect(error.problem?.detail).toBe('Users are managed in Keycloak');
  });

  it('parses a JSON string body', () => {
    const error = toApiError(new HttpErrorResponse({ status: 404, error: '{"detail":"Table not found"}' }));
    expect(error.message).toBe('Table not found');
    expect(error.isNotFound).toBeTrue();
  });

  it('falls back to a message per status when there is no problem body', () => {
    expect(toApiError(new HttpErrorResponse({ status: 0 })).message).toContain('Cannot reach');
    expect(toApiError(new HttpErrorResponse({ status: 403, error: '' })).message).toContain('permission');
    expect(toApiError(new HttpErrorResponse({ status: 500, error: 'not json' })).message).toContain('server');
    expect(toApiError(new HttpErrorResponse({ status: 418 })).message).toBe('The request failed.');
  });

  it('ignores a blank detail', () => {
    expect(toApiError(new HttpErrorResponse({ status: 400, error: { detail: '  ' } })).message).toBe(
      'The request is not valid.',
    );
  });

  it('errorMessage handles every kind of error', () => {
    expect(errorMessage(new ApiError(400, 'Bad'))).toBe('Bad');
    expect(errorMessage(new HttpErrorResponse({ status: 404, error: { detail: 'Gone' } }))).toBe('Gone');
    expect(errorMessage(new Error('plain'))).toBe('plain');
    expect(errorMessage('weird')).toBe('Something went wrong.');
    expect(errorMessage(null)).toBe('Something went wrong.');
  });

  it('lists the problems of a request with their path and span', () => {
    const http = new HttpErrorResponse({
      status: 400,
      error: { detail: 'The query is not valid', errors: [{ code: 'UNKNOWN_FIELD', message: 'Unknown field x', path: 'calculatedFields[0].expression', field: 'x', position: 4, length: 3 }, { code: 'X' }] },
    });
    expect(apiFieldErrors(http)).toEqual([
      { code: 'UNKNOWN_FIELD', message: 'Unknown field x', path: 'calculatedFields[0].expression', field: 'x', position: 4, length: 3 },
      { code: 'X', message: 'The query is not valid', path: null, field: null, position: null, length: null },
    ]);
    expect(apiFieldErrors(toApiError(http)).length).toBe(2);
  });

  it('turns any other failure into one problem without a place', () => {
    expect(apiFieldErrors(new ApiError(500, 'Boom'))).toEqual([{ code: '', message: 'Boom', path: null, field: null, position: null, length: null }]);
    expect(apiFieldErrors(new ApiError(400, 'Empty', { errors: [] }))[0].message).toBe('Empty');
    expect(apiFieldErrors('weird')[0].message).toBe('Something went wrong.');
  });
});
