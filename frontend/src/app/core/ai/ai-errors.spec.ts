import { ApiError } from '@core/http/api-error';
import { aiErrorMessage } from './ai-errors';

function err(status: number, detail?: string): ApiError {
  return new ApiError(status, detail ?? 'fallback', detail ? { status, detail } : null);
}

describe('aiErrorMessage', () => {
  it('explains that the assistant is not configured (503), not retryable', () => {
    const view = aiErrorMessage(err(503, 'AI assistant is not configured'));
    expect(view.message).toContain('not configured');
    expect(view.retryable).toBeFalse();
  });

  it('treats other 503s as provider rate limiting', () => {
    const view = aiErrorMessage(err(503, 'AI provider is rate limiting, try again'));
    expect(view.message).toContain('busy');
    expect(view.retryable).toBeTrue();
  });

  it('maps the per-user limit (429)', () => {
    expect(aiErrorMessage(err(429, 'Too many AI requests; wait a minute and try again')).message).toContain('too many AI requests');
  });

  it('separates credentials from unreadable output (502)', () => {
    const creds = aiErrorMessage(err(502, 'AI provider rejected the credentials'));
    expect(creds.message).toContain('credentials');
    expect(creds.retryable).toBeFalse();
    const unreadable = aiErrorMessage(err(502, 'The AI answer could not be read'));
    expect(unreadable.message).toContain('could not be used');
    expect(unreadable.retryable).toBeTrue();
  });

  it('maps timeouts (504)', () => {
    expect(aiErrorMessage(err(504)).message).toContain('too long');
  });

  it('shows the server reason for 422 unless the provider declined', () => {
    expect(aiErrorMessage(err(422, 'No dataset or catalog table matches the question')).message).toBe('No dataset or catalog table matches the question');
    expect(aiErrorMessage(err(422, 'The AI provider declined to answer')).message).toContain('declined');
    expect(aiErrorMessage(err(422)).message).toContain('could not answer');
  });

  it('maps 404, 403, network errors and the rest', () => {
    expect(aiErrorMessage(err(404, 'Not found')).message).toContain('not available');
    expect(aiErrorMessage(err(404, 'Dataset not found')).message).toBe('Dataset not found');
    expect(aiErrorMessage(err(403)).message).toContain('permission');
    expect(aiErrorMessage(err(0)).message).toContain('Cannot reach');
    expect(aiErrorMessage(err(400, 'Ask a question of at most 1000 characters')).message).toBe('Ask a question of at most 1000 characters');
    expect(aiErrorMessage(err(500)).retryable).toBeTrue();
    expect(aiErrorMessage(new Error('boom')).message).toBe('boom');
  });
});
