import { EmbeddedObjectType, EmbeddingReason, EvalMetrics, EvalOutcome } from '@core/api/ai-admin-models';
import { ApiError } from '@core/http/api-error';

/** Why Ask is keyword-only, in plain words, with what to do about it. */
export const REASON_TEXT: Readonly<Record<EmbeddingReason, { title: string; text: string }>> = {
  AI_DISABLED: {
    title: 'The AI model for metadata is off',
    text: 'Embeddings run on the metadata AI channel. A platform administrator turns it on under Admin → AI settings (or in the server environment: EASYBI_AI_METADATA_* settings, or with EASYBI_AI_METADATA_ENABLED blank, EASYBI_AI_ENABLED and the EASYBI_AI_* settings).',
  },
  NO_EMBEDDING_MODEL: {
    title: 'No embedding model is configured',
    text: 'Set an embedding model under Admin → AI settings, or EASYBI_AI_METADATA_EMBEDDING_MODEL or EASYBI_AI_EMBEDDING_MODEL in the environment (for example text-embedding-3-small, gemini-embedding-2 or a local nomic-embed-text), then rebuild.',
  },
  PROVIDER_UNSUPPORTED: {
    title: 'The provider has no embeddings',
    text: 'The configured AI provider cannot create embeddings. Use OpenAI, Gemini or an OpenAI-compatible server with an embeddings endpoint.',
  },
  PGVECTOR_MISSING: {
    title: 'The database cannot store vectors',
    text: "EasyBI's own PostgreSQL database has no pgvector extension. Install it (the pgvector/pgvector image has it) and restart the API.",
  },
  NOT_EMBEDDED: {
    title: 'Nothing is embedded yet',
    text: 'Embeddings are set up, but the catalog has not been embedded with this model. Rebuild to embed it.',
  },
  REINDEX_REQUIRED: {
    title: 'The stored embeddings no longer match',
    text: 'They were made by another embedding model or with another vector length, so Ask ignores them. Rebuild to embed the catalog again with the current model.',
  },
};

/** Reasons a rebuild cannot fix: the server's settings must change first. */
export const BLOCKING_REASONS: readonly EmbeddingReason[] = ['AI_DISABLED', 'NO_EMBEDDING_MODEL', 'PROVIDER_UNSUPPORTED', 'PGVECTOR_MISSING'];

export const OBJECT_LABELS: Readonly<Record<EmbeddedObjectType, string>> = {
  TABLE: 'Tables',
  COLUMN: 'Columns',
  GLOSSARY_TERM: 'Glossary terms',
  DATASET: 'Datasets',
  DATASET_FIELD: 'Dataset fields',
};

export const OUTCOME_META: Readonly<Record<EvalOutcome, { label: string; tone: 'success' | 'warning' | 'danger' | 'neutral' }>> = {
  ANSWERED: { label: 'Answered', tone: 'success' },
  CLARIFICATION: { label: 'Asked back', tone: 'warning' },
  NO_ANSWER: { label: 'No answer', tone: 'neutral' },
  ERROR: { label: 'Error', tone: 'danger' },
};

/** 0–100 of `part` in `whole` (0 when `whole` is 0). */
export function percentOf(part: number, whole: number): number {
  if (!whole) return 0;
  return Math.max(0, Math.min(100, Math.round((part / whole) * 100)));
}

/** A rate or score (0–1) as "83%", or "—". */
export function pct(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—';
  return `${Math.round(value * 1000) / 10}%`;
}

/** The difference of two rates in percentage points ("+4.2 pts"), or null when either is missing. */
export function deltaPoints(a: number | null | undefined, b: number | null | undefined): { text: string; sign: -1 | 0 | 1 } | null {
  if (a === null || a === undefined || b === null || b === undefined) return null;
  const d = Math.round((b - a) * 1000) / 10;
  const sign = d > 0 ? 1 : d < 0 ? -1 : 0;
  return { text: `${d > 0 ? '+' : ''}${d} pts`, sign };
}

/** The headline metrics of a run, in display order. */
export const METRIC_TILES: readonly { key: keyof EvalMetrics; label: string; hint: string }[] = [
  { key: 'meanRecallAtK', label: 'Table recall@k', hint: 'Share of the expected tables among the top k tables retrieval offered.' },
  { key: 'meanTableRecall', label: 'Tables in the answer', hint: "Share of the expected tables in the answer's dataset." },
  { key: 'meanDefinitionScore', label: 'Definition score', hint: 'Mean F1 of dimensions, measures, filters, HAVING, top N and formulas.' },
  { key: 'exactMatchRate', label: 'Exact match', hint: 'Every table and every part of the definition right.' },
  { key: 'executionSuccessRate', label: 'Execution success', hint: 'Drafted queries that ran without an error.' },
  { key: 'resultMatchRate', label: 'Result match', hint: 'Executed queries whose rows passed the expected checks.' },
];

/** A 503 from an AI admin endpoint: no provider is configured (or it is busy). */
export function isAiOff(error: unknown): boolean {
  return error instanceof ApiError && error.status === 503;
}
