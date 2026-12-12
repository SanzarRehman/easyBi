import { DocumentFact, DocumentKind, FactKind, FactPayload, KnowledgeDocument } from '@core/api/knowledge-models';

export const DOCUMENT_KINDS: readonly { value: DocumentKind; label: string }[] = [
  { value: 'CR', label: 'Change request' },
  { value: 'SPEC', label: 'Specification' },
  { value: 'POLICY', label: 'Policy' },
  { value: 'GLOSSARY', label: 'Glossary' },
  { value: 'OTHER', label: 'Other' },
];

export const FACT_KINDS: readonly FactKind[] = ['TERM', 'METRIC', 'TABLE', 'COLUMN', 'JOIN', 'CHANGE'];

export const FACT_LABELS: Record<FactKind, { label: string; applies: string }> = {
  TERM: { label: 'Term', applies: 'Approving adds a draft glossary term.' },
  METRIC: { label: 'Metric', applies: 'Approving adds a draft glossary term with this formula.' },
  TABLE: { label: 'Table meaning', applies: 'Approving sets the table’s description as reviewed.' },
  COLUMN: { label: 'Column meaning', applies: 'Approving sets the column’s description and code meanings as reviewed.' },
  JOIN: { label: 'Join', applies: 'Approving adds the join as verified (or approves the one the scan suggested).' },
  CHANGE: { label: 'Change', applies: 'Approving records that the change was seen; nothing else changes.' },
};

export const ACCEPTED_FILES = '.pdf,.docx,.txt,.md,.markdown';

export function documentKindLabel(kind: DocumentKind): string {
  return DOCUMENT_KINDS.find((k) => k.value === kind)?.label ?? kind;
}

/** "Reading 4 of 10 parts", "12 facts to review", "Not read yet", ... */
export function readLabel(doc: KnowledgeDocument): string {
  switch (doc.readStatus) {
    case 'NEW':
      return 'Not read yet';
    case 'RUNNING':
      return `Reading: ${doc.readChunks} of ${doc.chunks} parts`;
    case 'FAILED':
      return 'Reading failed';
    default:
      return doc.pending ? `${doc.pending} ${doc.pending === 1 ? 'fact' : 'facts'} to review` : 'Reviewed';
  }
}

export function readPercent(doc: KnowledgeDocument): number {
  return doc.chunks ? Math.min(100, Math.round((doc.readChunks / doc.chunks) * 100)) : 0;
}

/** A short title for the fact: the term's name, "orders.status", "orders → customer", the change summary. */
export function factTitle(f: DocumentFact): string {
  const p = f.payload;
  switch (f.kind) {
    case 'TERM':
    case 'METRIC':
      return str(p['name']);
    case 'TABLE':
      return str(p['table']);
    case 'COLUMN':
      return `${str(p['table'])}.${str(p['column'])}`;
    case 'JOIN':
      return `${str(p['fromTable'])}.${list(p['fromColumns']).join(', ')} → ${str(p['toTable'])}.${list(p['toColumns']).join(', ')}`;
    case 'CHANGE':
      return `${str(p['action'])}: ${str(p['summary'])}`;
  }
}

/** The fact's text and details as label/value rows, for reading. */
export function factRows(f: DocumentFact): { label: string; value: string; mono?: boolean }[] {
  const p = f.payload;
  const rows: { label: string; value: string; mono?: boolean }[] = [];
  const add = (label: string, value: string, mono = false) => value && rows.push({ label, value, mono });
  switch (f.kind) {
    case 'TERM':
      add('Definition', str(p['definition']));
      add('Synonyms', list(p['synonyms']).join(', '));
      break;
    case 'METRIC':
      add('Definition', str(p['definition']));
      add('Table', str(p['table']), true);
      add('Formula', str(p['expression']), true);
      add('Only rows where', str(p['filter']), true);
      add('Unit', str(p['unit']));
      break;
    case 'TABLE':
    case 'COLUMN':
      add('Proposed', str(p['description']));
      add('Now', f.current ?? '');
      add('Codes', values(p['values']).map((v) => `${v.value} = ${v.meaning}`).join('; '));
      break;
    case 'JOIN':
      break;
    case 'CHANGE':
      add('Tables', list(p['tables']).join(', '), true);
      break;
  }
  return rows;
}

// ---- editing: every kind as a few plain fields

export type FieldType = 'text' | 'long' | 'list' | 'values' | 'action';

export interface FactField {
  key: string;
  label: string;
  type: FieldType;
  mono?: boolean;
  hint?: string;
}

const FIELDS: Record<FactKind, FactField[]> = {
  TERM: [
    { key: 'name', label: 'Name', type: 'text' },
    { key: 'definition', label: 'Definition', type: 'long' },
    { key: 'synonyms', label: 'Synonyms', type: 'list', hint: 'Separated by commas' },
  ],
  METRIC: [
    { key: 'name', label: 'Name', type: 'text' },
    { key: 'definition', label: 'Definition', type: 'long' },
    { key: 'table', label: 'Table', type: 'text', mono: true },
    { key: 'expression', label: 'Formula', type: 'long', mono: true, hint: 'Columns in brackets, e.g. SUM([amount])' },
    { key: 'filter', label: 'Only rows where', type: 'text', mono: true },
    { key: 'unit', label: 'Unit', type: 'text' },
  ],
  TABLE: [
    { key: 'table', label: 'Table', type: 'text', mono: true },
    { key: 'description', label: 'Description', type: 'long' },
  ],
  COLUMN: [
    { key: 'table', label: 'Table', type: 'text', mono: true },
    { key: 'column', label: 'Column', type: 'text', mono: true },
    { key: 'description', label: 'Description', type: 'long' },
    { key: 'values', label: 'Code meanings', type: 'values', hint: 'One “value = meaning” per line' },
  ],
  JOIN: [
    { key: 'fromTable', label: 'From table', type: 'text', mono: true },
    { key: 'fromColumns', label: 'Columns', type: 'list', mono: true, hint: 'Separated by commas' },
    { key: 'toTable', label: 'To table', type: 'text', mono: true },
    { key: 'toColumns', label: 'Columns', type: 'list', mono: true, hint: 'Same number, same order' },
  ],
  CHANGE: [
    { key: 'action', label: 'Action', type: 'action' },
    { key: 'summary', label: 'Summary', type: 'long' },
    { key: 'tables', label: 'Tables', type: 'list', mono: true, hint: 'Separated by commas' },
  ],
};

export const CHANGE_ACTIONS = ['ADD', 'CHANGE', 'REMOVE', 'OTHER'] as const;

export function factFields(kind: FactKind): FactField[] {
  return FIELDS[kind];
}

/** The payload as form text: lists joined by commas, code meanings one per line. */
export function toForm(kind: FactKind, payload: FactPayload): Record<string, string> {
  const form: Record<string, string> = {};
  for (const f of FIELDS[kind]) {
    const value = payload[f.key];
    form[f.key] =
      f.type === 'list' ? list(value).join(', ') : f.type === 'values' ? values(value).map((v) => `${v.value} = ${v.meaning}`).join('\n') : str(value);
  }
  return form;
}

/** The form back as a payload; empty fields are left out (the server says which are required). */
export function fromForm(kind: FactKind, form: Record<string, string>): FactPayload {
  const payload: FactPayload = {};
  for (const f of FIELDS[kind]) {
    const text = (form[f.key] ?? '').trim();
    if (f.type === 'list') {
      payload[f.key] = text
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean);
    } else if (f.type === 'values') {
      payload[f.key] = text
        .split('\n')
        .map((line) => line.split('='))
        .filter((parts) => parts.length >= 2 && parts[0].trim() && parts.slice(1).join('=').trim())
        .map((parts) => ({ value: parts[0].trim(), meaning: parts.slice(1).join('=').trim() }));
    } else if (text) {
      payload[f.key] = text;
    }
  }
  return payload;
}

/** The excerpt cut around the quote, so it can be highlighted; whole text when the quote is not found as is. */
export function highlight(text: string, quote: string): { before: string; match: string; after: string } {
  const at = quote ? text.toLowerCase().indexOf(quote.toLowerCase()) : -1;
  return at < 0
    ? { before: text, match: '', after: '' }
    : { before: text.slice(0, at), match: text.slice(at, at + quote.length), after: text.slice(at + quote.length) };
}

/** Where the approved fact went, as a router link. */
export function appliedLink(ref: string | null): { label: string; path: (string | number)[] } | null {
  const [type, id] = (ref ?? '').split(':');
  const n = Number(id);
  if (!id || !Number.isFinite(n)) return null;
  switch (type) {
    case 'term':
      return { label: 'Open the term', path: ['/glossary/terms', n] };
    case 'table':
      return { label: 'Open the table', path: ['/catalog/tables', n] };
    case 'relationship':
      return { label: 'Open the relationships', path: ['/catalog/relationships'] };
    default:
      return null;
  }
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function str(value: unknown): string {
  return typeof value === 'string' ? value : value == null ? '' : String(value);
}

function list(value: unknown): string[] {
  return Array.isArray(value) ? value.map(str).filter(Boolean) : [];
}

function values(value: unknown): { value: string; meaning: string }[] {
  return Array.isArray(value)
    ? value
        .filter((v): v is Record<string, unknown> => !!v && typeof v === 'object')
        .map((v) => ({ value: str(v['value']), meaning: str(v['meaning']) }))
    : [];
}
