import { ApiError, errorMessage } from '@core/http/api-error';

export interface AiErrorView {
  message: string;
  /** Trying again later may help (rate limits, timeouts, busy provider). */
  retryable: boolean;
}

/**
 * A friendly message for an error from an AI endpoint. The backend answers (RFC 9457 `detail`):
 * 503 not configured / provider rate limiting, 429 per-user limit, 502 credentials or unreadable output,
 * 504 timeout, 422 provider declined or no dataset fits, 404 dataset not visible, 400 invalid request.
 */
export function aiErrorMessage(error: unknown): AiErrorView {
  if (!(error instanceof ApiError)) {
    return { message: errorMessage(error), retryable: true };
  }
  const detail = (error.problem?.detail ?? '').trim();
  const lower = detail.toLowerCase();
  switch (error.status) {
    case 0:
      return { message: 'Cannot reach the EasyBI server. Check your connection and try again.', retryable: true };
    case 503:
      if (lower.includes('not configured')) {
        return { message: 'The AI assistant is not configured on this server. Ask an administrator to turn it on.', retryable: false };
      }
      return { message: 'The AI provider is busy right now (rate limited). Wait a moment and try again.', retryable: true };
    case 429:
      return { message: 'You have sent too many AI requests in the last minute. Wait a minute and try again.', retryable: true };
    case 502:
      if (lower.includes('credential')) {
        return { message: 'The AI provider rejected the server’s credentials. An administrator needs to check the AI settings.', retryable: false };
      }
      return { message: 'The AI answer could not be used. Try again, or rephrase the question.', retryable: true };
    case 504:
      return { message: 'The AI provider took too long to answer. Try again, or ask a simpler question.', retryable: true };
    case 422:
      if (lower.includes('declined')) {
        return { message: 'The AI provider declined to answer this. Try rephrasing the question.', retryable: false };
      }
      return { message: detail || 'The AI could not answer this question with the data you can use.', retryable: false };
    case 404:
      return { message: detail && detail !== 'Not found' ? detail : 'That report or dataset is not available to you.', retryable: false };
    case 403:
      return { message: 'You do not have permission to use the AI assistant here.', retryable: false };
    default:
      return { message: error.message, retryable: error.status >= 500 };
  }
}
