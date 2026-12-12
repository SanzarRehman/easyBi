// Pure helpers of the AI description review: which review request a button sends.
import { ColumnDescription, ColumnReview, ColumnRole, DescriptionView, ReviewRequest, ReviewStatus, TableKind, ValueMeaning } from '@core/api/models';

export const TABLE_KINDS: readonly { value: TableKind; label: string; hint: string }[] = [
  { value: 'FACT', label: 'Events', hint: 'One row per thing that happened (orders, task executions)' },
  { value: 'ENTITY', label: 'Things', hint: 'Things the business talks about, with their attributes' },
  { value: 'LOOKUP', label: 'Code list', hint: 'A short list of codes and their labels' },
  { value: 'BRIDGE', label: 'Link table', hint: 'Links rows of two other tables' },
  { value: 'HISTORY', label: 'History', hint: 'Past states, an audit trail or an archive' },
  { value: 'CONFIG', label: 'Settings', hint: 'Settings or definitions of the system' },
  { value: 'TECHNICAL', label: 'Technical', hint: 'Internal plumbing: locks, queues, versions' },
  { value: 'OTHER', label: 'Other', hint: '' },
];

export const COLUMN_ROLES: readonly { value: ColumnRole; label: string }[] = [
  { value: 'IDENTIFIER', label: 'Row id' },
  { value: 'REFERENCE', label: 'Points to another table' },
  { value: 'CODE', label: 'Code or category' },
  { value: 'NAME', label: 'Name or label' },
  { value: 'TEXT', label: 'Free text' },
  { value: 'MEASURE', label: 'Amount or quantity' },
  { value: 'DATE', label: 'Date' },
  { value: 'TIMESTAMP', label: 'Date and time' },
  { value: 'FLAG', label: 'Yes or no' },
  { value: 'VERSION', label: 'Revision counter' },
  { value: 'TECHNICAL', label: 'Technical' },
  { value: 'OTHER', label: 'Other' },
];

/** Roles whose code values can have meanings. */
export function hasCodes(role: string | null | undefined): boolean {
  return role === 'CODE' || role === 'FLAG';
}

/** What a reviewer changed on a column besides its text: role, unit and code meanings (as "value = meaning" lines). */
export interface ColumnExtras {
  role?: string;
  unit?: string;
  codes?: string;
}

/** The table's kind and grain as edited. */
export interface TableExtras {
  kind?: string;
  grain?: string;
}

/** Text the reviewer typed, or null when it is the suggestion unchanged (the server keeps the suggestion). */
export function editedText(original: string | null, current: string | null | undefined): string | null {
  const text = (current ?? '').trim();
  return text && text !== (original ?? '').trim() ? text : null;
}

/** Code meanings as lines of "value = meaning". */
export function formatCodes(values: ValueMeaning[] | null | undefined): string {
  return (values ?? []).map((v) => `${v.value} = ${v.meaning}`).join('\n');
}

/** Lines of "value = meaning" (split at the first "="); lines without both parts are skipped. */
export function parseCodes(text: string): ValueMeaning[] {
  const values: ValueMeaning[] = [];
  for (const line of text.split('\n')) {
    const at = line.indexOf('=');
    if (at < 0) continue;
    const value = line.slice(0, at).trim();
    const meaning = line.slice(at + 1).trim();
    if (value && meaning) values.push({ value, meaning });
  }
  return values;
}

/** The fields of a column review that differ from the draft; nothing when the reviewer changed nothing. */
export function columnChanges(column: ColumnDescription | undefined, extras: ColumnExtras | undefined): Partial<ColumnReview> {
  if (!column || !extras) return {};
  const changes: Partial<ColumnReview> = {};
  if (extras.role !== undefined && extras.role !== (column.role ?? '')) changes.role = (extras.role || 'OTHER') as ColumnRole;
  if (extras.unit !== undefined && extras.unit.trim() !== (column.unit ?? '')) changes.unit = extras.unit.trim();
  if (extras.codes !== undefined && extras.codes.trim() !== formatCodes(column.values).trim()) changes.values = parseCodes(extras.codes);
  return changes;
}

function tableChanges(view: DescriptionView, extras: TableExtras | undefined): Partial<ReviewRequest> {
  if (!extras) return {};
  const changes: Partial<ReviewRequest> = {};
  if (extras.kind !== undefined && extras.kind && extras.kind !== (view.kind ?? '')) changes.kind = extras.kind as TableKind;
  if (extras.grain !== undefined && extras.grain.trim() !== (view.grain ?? '')) changes.grain = extras.grain.trim();
  return changes;
}

/** One column: approve (with the reviewer's edits) or reject. Leaves the table description alone. */
export function columnReview(view: DescriptionView, name: string, status: ReviewStatus, text?: string | null, extras?: ColumnExtras): ReviewRequest {
  const column = view.columns.find((c) => c.name === name);
  const edit = status === 'APPROVED' ? editedText(column?.aiDescription ?? null, text) : null;
  const changes = status === 'APPROVED' ? columnChanges(column, extras) : {};
  return { status: null, columns: [{ name, status, ...(edit ? { description: edit } : {}), ...changes }] };
}

/** The table description, kind and grain only (columns untouched: empty list). */
export function tableReview(view: DescriptionView, status: ReviewStatus, text?: string | null, extras?: TableExtras): ReviewRequest {
  const edit = status === 'APPROVED' ? editedText(view.aiDescription, text) : null;
  const changes = status === 'APPROVED' ? tableChanges(view, extras) : {};
  return { status, ...(edit ? { description: edit } : {}), ...changes, columns: [] };
}

/**
 * Everything pending at once: the table when its suggestion is pending, and every SUGGESTED column, with the
 * reviewer's edits. Null when nothing is pending.
 */
export function reviewAll(
  view: DescriptionView,
  status: ReviewStatus,
  tableText: string | null,
  columnTexts: Record<string, string>,
  columnExtras: Partial<Record<string, ColumnExtras>> = {},
  tableExtras?: TableExtras,
): ReviewRequest | null {
  const pending = view.columns.filter((c) => c.aiStatus === 'SUGGESTED');
  const tablePending = view.aiStatus === 'SUGGESTED';
  if (!tablePending && !pending.length) return null;
  const approving = status === 'APPROVED';
  const columns: ColumnReview[] = pending.map((c) => {
    const edit = approving ? editedText(c.aiDescription, columnTexts[c.name]) : null;
    return { name: c.name, status, ...(edit ? { description: edit } : {}), ...(approving ? columnChanges(c, columnExtras[c.name]) : {}) };
  });
  const edit = tablePending && approving ? editedText(view.aiDescription, tableText) : null;
  const changes = tablePending && approving ? tableChanges(view, tableExtras) : {};
  return { status: tablePending ? status : null, ...(edit ? { description: edit } : {}), ...changes, columns };
}

export function pendingCount(view: DescriptionView): number {
  return (view.aiStatus === 'SUGGESTED' ? 1 : 0) + view.columns.filter((c) => c.aiStatus === 'SUGGESTED').length;
}
