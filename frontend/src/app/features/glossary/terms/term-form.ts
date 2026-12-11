import { aiErrorMessage } from '@core/ai/ai-errors';
import { ApiError } from '@core/http/api-error';

/** Synonyms typed one per line or separated by commas; blanks and case-insensitive repeats dropped. */
export function parseSynonyms(text: string): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of text.split(/[\n,]/)) {
    const s = raw.trim();
    if (s && !seen.has(s.toLowerCase())) {
      seen.add(s.toLowerCase());
      result.push(s);
    }
  }
  return result;
}

/** A 409 because someone else saved the term after it was loaded (expectedVersion no longer matches). */
export function isStaleVersion(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409 && /changed by someone else|version/i.test(error.problem?.detail ?? error.message);
}

/** Friendly text for an ai-draft failure; AI being off (503) is normal, not an error. */
export function aiDraftMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 503 && !/busy|rate/i.test(error.problem?.detail ?? '')) {
    return 'AI drafting is turned off on this server. Write the definition yourself, or ask an administrator to set up the AI assistant.';
  }
  return aiErrorMessage(error).message;
}
