import { FailedStage, LineageType, ProfileNote, RelCardinality, RelMethod, RelState } from '@core/api/graph-models';
import { ApiError } from '@core/http/api-error';

export const STATE_LABELS: Record<RelState, string> = {
  VERIFIED: 'Verified',
  PENDING_REVIEW: 'Pending review',
  REJECTED: 'Rejected',
  INFERRED: 'Inferred',
};

/** Badge tone per state (always shown with the label, never colour alone). */
export const STATE_TONES: Record<RelState, string> = {
  VERIFIED: 'success',
  PENDING_REVIEW: 'warning',
  REJECTED: 'danger',
  INFERRED: 'info',
};

export const METHOD_LABELS: Record<RelMethod, string> = {
  DATABASE_CONSTRAINT: 'Foreign key',
  VIEW_LINEAGE: 'View lineage',
  NAME_INFERENCE: 'Name match',
  VALUE_PROFILE: 'Value profile',
  AI_SUGGESTION: 'AI suggestion',
  HUMAN_DEFINED: 'Defined by hand',
};

export const CARDINALITY_LABELS: Record<RelCardinality, string> = {
  MANY_TO_ONE: 'Many to one',
  ONE_TO_ONE: 'One to one',
  ONE_TO_MANY: 'One to many',
  MANY_TO_MANY: 'Many to many',
};

/** Compact cardinality: N:1, 1:1, 1:N, N:N. */
export const CARDINALITY_SHORT: Record<RelCardinality, string> = {
  MANY_TO_ONE: 'N:1',
  ONE_TO_ONE: '1:1',
  ONE_TO_MANY: '1:N',
  MANY_TO_MANY: 'N:N',
};

export const STAGE_LABELS: Record<FailedStage, string> = {
  SCHEMA_ACCESS: 'Schema access',
  PRIVILEGES: 'Privileges',
  VIEW_DEFINITION: 'View definition',
  COLUMNS: 'Columns',
  VIEW_LINEAGE: 'View lineage',
};

export const NOTE_LABELS: Record<string, { label: string; hint: string }> = {
  POLICY: { label: 'Policy', hint: 'A column policy hides or masks this column: no values are shown.' },
  HIGH_CARDINALITY: { label: 'High cardinality', hint: 'Almost every value is different; top values are left out.' },
  UNSUPPORTED_TYPE: { label: 'Unsupported type', hint: 'This data type is not profiled.' },
  NOT_ORDERABLE: { label: 'No min/max', hint: 'Minimum and maximum are not computed for this type.' },
};

export function noteLabel(note: ProfileNote): { label: string; hint: string } {
  return NOTE_LABELS[note] ?? { label: note, hint: '' };
}

export const LINEAGE_TYPES: readonly LineageType[] = ['TABLE', 'COLUMN', 'DATASET', 'REPORT', 'DASHBOARD'];

/** Route segment (lower case) to lineage type, or null. */
export function lineageType(segment: string | null | undefined): LineageType | null {
  const upper = (segment ?? '').toUpperCase() as LineageType;
  return LINEAGE_TYPES.includes(upper) ? upper : null;
}

/** "92%" for a 0–1 confidence. */
export function confidencePct(confidence: number | null | undefined): string {
  return confidence === null || confidence === undefined ? '—' : `${Math.round(confidence * 100)}%`;
}

/** Evidence as short "key: value" lines for a tooltip or a details list. */
export function evidenceLines(evidence: Record<string, unknown> | null | undefined): string[] {
  if (!evidence) return [];
  return Object.entries(evidence)
    .filter(([, v]) => v !== null && v !== undefined && v !== '')
    .map(([k, v]) => `${humanize(k)}: ${Array.isArray(v) ? v.join(', ') : typeof v === 'object' ? JSON.stringify(v) : String(v)}`);
}

/** camelCase or SNAKE_CASE to "Sentence case". */
export function humanize(key: string): string {
  const words = key
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/_/g, ' ')
    .trim()
    .toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The graph (Neo4j) is down: 503 "Graph unavailable". */
export function isGraphUnavailable(error: unknown): boolean {
  return error instanceof ApiError && error.status === 503;
}
