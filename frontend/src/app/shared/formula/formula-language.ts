// The client side of the formula language (backend README, "Formula language"): the function catalogue for
// autocomplete and signature help, where the caret is (inside `[`, after a word, inside a call), and how a
// server error span maps onto the text. Pure functions: the editor component and its specs share them.
// The server parses and checks every formula; nothing here decides whether a formula is valid.

import { ApiFieldError, FieldDataType } from '@core/api/models';

export interface FormulaFunction {
  name: string;
  signature: string;
  help: string;
  /** Aggregates make an aggregate formula. */
  aggregate?: boolean;
}

export const FORMULA_FUNCTIONS: readonly FormulaFunction[] = [
  { name: 'IF', signature: 'IF(condition, then, else)', help: 'then when the condition is true, else otherwise (else is optional).' },
  { name: 'COALESCE', signature: 'COALESCE(a, b, …)', help: 'The first value that is not empty.' },
  { name: 'NULLIF', signature: 'NULLIF(a, b)', help: 'Empty when a equals b, else a. Handy to avoid dividing by 0.' },
  { name: 'CONCAT', signature: 'CONCAT(a, b, …)', help: 'Joins texts; numbers and dates are written as text.' },
  { name: 'UPPER', signature: 'UPPER(text)', help: 'The text in capitals.' },
  { name: 'LOWER', signature: 'LOWER(text)', help: 'The text in lower case.' },
  { name: 'TRIM', signature: 'TRIM(text)', help: 'The text without leading and trailing spaces.' },
  { name: 'LENGTH', signature: 'LENGTH(text)', help: 'The number of characters.' },
  { name: 'LEFT', signature: 'LEFT(text, n)', help: 'The first n characters.' },
  { name: 'RIGHT', signature: 'RIGHT(text, n)', help: 'The last n characters.' },
  { name: 'YEAR', signature: 'YEAR(date)', help: 'The year as a number.' },
  { name: 'QUARTER', signature: 'QUARTER(date)', help: 'The quarter (1–4).' },
  { name: 'MONTH', signature: 'MONTH(date)', help: 'The month (1–12).' },
  { name: 'DAY', signature: 'DAY(date)', help: 'The day of the month (1–31).' },
  { name: 'DATE_TRUNC', signature: "DATE_TRUNC('month', date)", help: "The start of the period: 'day', 'week', 'month', 'quarter' or 'year'." },
  { name: 'DATEDIFF', signature: "DATEDIFF('day', start, end)", help: "Periods between two dates: 'day', 'week', 'month', 'quarter' or 'year'." },
  { name: 'TODAY', signature: 'TODAY()', help: "Today's date on the server." },
  { name: 'ROUND', signature: 'ROUND(x, digits)', help: 'Rounded to 0–10 decimals (digits is optional, default 0).' },
  { name: 'ABS', signature: 'ABS(x)', help: 'The value without its sign.' },
  { name: 'FLOOR', signature: 'FLOOR(x)', help: 'Rounded down to a whole number.' },
  { name: 'CEIL', signature: 'CEIL(x)', help: 'Rounded up to a whole number.' },
  { name: 'SUM', signature: 'SUM(x)', help: 'Total over the group.', aggregate: true },
  { name: 'AVG', signature: 'AVG(x)', help: 'Average over the group.', aggregate: true },
  { name: 'MIN', signature: 'MIN(x)', help: 'Smallest value in the group.', aggregate: true },
  { name: 'MAX', signature: 'MAX(x)', help: 'Largest value in the group.', aggregate: true },
  { name: 'COUNT', signature: 'COUNT([field]) or COUNT()', help: 'Values that are not empty, or rows with COUNT().', aggregate: true },
  { name: 'COUNT_DISTINCT', signature: 'COUNT_DISTINCT(x)', help: 'Different values in the group.', aggregate: true },
];

/** Words that are not functions (shown after the functions when they match). */
export const FORMULA_KEYWORDS: readonly string[] = ['AND', 'OR', 'NOT', 'IS', 'NULL', 'IN', 'CASE', 'WHEN', 'THEN', 'ELSE', 'END', 'TRUE', 'FALSE'];

/** A field the formula may name: dataset fields, dataset formulas and (in reports) ad hoc formulas. */
export interface FormulaField {
  name: string;
  label: string;
  dataType: FieldDataType | null;
  /** A formula itself (shown with an fx mark). */
  calculated?: boolean;
}

export type CompletionContext =
  | { kind: 'field'; start: number; end: number; query: string; closed: boolean }
  | { kind: 'function'; start: number; end: number; query: string };

/** For each offset: is it inside a text literal ('…', with '' as an escaped quote; the quotes count as inside). */
export function stringMask(text: string): boolean[] {
  const mask = new Array<boolean>(text.length + 1).fill(false);
  let open = false;
  for (let i = 0; i < text.length; i++) {
    if (text[i] === "'") {
      if (open && text[i + 1] === "'") {
        mask[i] = mask[i + 1] = true;
        i++;
        continue;
      }
      mask[i] = true;
      open = !open;
      continue;
    }
    mask[i] = open;
  }
  mask[text.length] = open;
  return mask;
}

/** True when the caret at `index` is inside a text literal. */
export function inString(text: string, index: number): boolean {
  let open = false;
  for (let i = 0; i < index; i++) {
    if (text[i] === "'") {
      if (open && text[i + 1] === "'" && i + 1 < index) {
        i++;
        continue;
      }
      open = !open;
    }
  }
  return open;
}

/** Start of the unclosed `[` before the caret, or -1 (never inside text). */
function openBracket(text: string, caret: number): number {
  for (let i = caret - 1; i >= 0; i--) {
    const c = text[i];
    if (c === ']' || c === '\n') return -1;
    if (c === '[') return inString(text, i) ? -1 : i;
  }
  return -1;
}

/**
 * What to suggest at the caret: fields after an unclosed `[` (the query is the text typed since), functions while
 * typing a word of letters (at least one), nothing inside text or right after a number.
 */
export function completionContext(text: string, caret: number): CompletionContext | null {
  const bracket = openBracket(text, caret);
  if (bracket >= 0) {
    let end = caret;
    while (end < text.length && text[end] !== ']' && text[end] !== '[' && text[end] !== '\n') end++;
    const closed = text[end] === ']';
    return { kind: 'field', start: bracket, end: closed ? end + 1 : caret, query: text.slice(bracket + 1, caret), closed };
  }
  if (inString(text, caret)) return null;
  let start = caret;
  while (start > 0 && /[A-Za-z_]/.test(text[start - 1])) start--;
  if (start === caret || (start > 0 && /[0-9.]/.test(text[start - 1]))) return null;
  let end = caret;
  while (end < text.length && /[A-Za-z_]/.test(text[end])) end++;
  return { kind: 'function', start, end, query: text.slice(start, caret) };
}

/** Fields matching the typed text (name or label, prefix matches first), at most `max`. */
export function matchFields(fields: readonly FormulaField[], query: string, max = 50): FormulaField[] {
  const q = query.trim().toLowerCase();
  if (!q) return fields.slice(0, max);
  const starts: FormulaField[] = [];
  const contains: FormulaField[] = [];
  for (const f of fields) {
    const name = f.name.toLowerCase();
    const label = f.label.toLowerCase();
    if (name.startsWith(q) || label.startsWith(q)) starts.push(f);
    else if (name.includes(q) || label.includes(q)) contains.push(f);
  }
  return [...starts, ...contains].slice(0, max);
}

/** Functions whose name starts with the typed word (case-insensitive). */
export function matchFunctions(query: string): FormulaFunction[] {
  const q = query.toUpperCase();
  return q ? FORMULA_FUNCTIONS.filter((f) => f.name.startsWith(q)) : [];
}

export interface Edit {
  text: string;
  caret: number;
}

/** Replaces the context's span with `[name]`, or with `NAME(` (and `)` when the call needs no arguments). */
export function applyCompletion(text: string, context: CompletionContext, value: string): Edit {
  if (context.kind === 'field') {
    const insert = `[${value}]`;
    return { text: text.slice(0, context.start) + insert + text.slice(context.end), caret: context.start + insert.length };
  }
  const noArgs = value === 'TODAY';
  const hasParen = text[context.end] === '(';
  const insert = hasParen ? value : noArgs ? `${value}()` : `${value}(`;
  const caret = context.start + insert.length + (hasParen ? 1 : 0);
  return { text: text.slice(0, context.start) + insert + text.slice(context.end), caret };
}

/** The function call the caret is inside (innermost), for signature help; null outside any call. */
export function enclosingCall(text: string, caret: number): FormulaFunction | null {
  const mask = stringMask(text);
  let depth = 0;
  for (let i = caret - 1; i >= 0; i--) {
    const c = text[i];
    if (mask[i]) continue;
    if (c === ')') depth++;
    else if (c === '(') {
      if (depth > 0) {
        depth--;
        continue;
      }
      let j = i;
      while (j > 0 && text[j - 1] === ' ') j--;
      let s = j;
      while (s > 0 && /[A-Za-z_]/.test(text[s - 1])) s--;
      const name = text.slice(s, j).toUpperCase();
      return FORMULA_FUNCTIONS.find((f) => f.name === name) ?? null;
    }
  }
  return null;
}

export interface Segment {
  text: string;
  /** The error message when this part of the text is the error's span. */
  error: string | null;
}

/**
 * The text split around the first error that has a position, for the underline overlay. A zero-length or
 * out-of-range span still marks one character (the last one at the end of the text), so it stays visible.
 */
export function errorSegments(text: string, errors: readonly Pick<ApiFieldError, 'message' | 'position' | 'length'>[]): Segment[] {
  const err = errors.find((e) => typeof e.position === 'number');
  if (!err || err.position === null || !text.length) return [{ text, error: null }];
  let start = Math.max(0, Math.min(err.position, text.length));
  let end = Math.min(text.length, start + Math.max(1, err.length ?? 1));
  if (start >= text.length) {
    start = text.length - 1;
    end = text.length;
  }
  const parts: Segment[] = [];
  if (start > 0) parts.push({ text: text.slice(0, start), error: null });
  parts.push({ text: text.slice(start, end), error: err.message });
  if (end < text.length) parts.push({ text: text.slice(end), error: null });
  return parts;
}

/** Line and column (1-based) of an offset, for "line 2, column 5". */
export function lineColumn(text: string, position: number): { line: number; column: number } {
  const before = text.slice(0, Math.max(0, position));
  const lines = before.split('\n');
  return { line: lines.length, column: lines[lines.length - 1].length + 1 };
}

/** A field name from a label: "Profit margin %" → "profit_margin". Names are `[a-z][a-z0-9_]{0,62}`. */
export function nameFromLabel(label: string): string {
  const slug = label
    .toLowerCase()
    .normalize('NFKD')
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 63);
  if (!slug) return '';
  return /^[a-z]/.test(slug) ? slug : `f_${slug}`.slice(0, 63);
}

export const FIELD_NAME_PATTERN = /^[a-z][a-z0-9_]{0,62}$/;

/** A name not in `taken`: `name`, else `name_2`, `name_3`, … */
export function uniqueName(name: string, taken: ReadonlySet<string>): string {
  if (!taken.has(name)) return name;
  for (let i = 2; ; i++) {
    const candidate = `${name.slice(0, 60)}_${i}`;
    if (!taken.has(candidate)) return candidate;
  }
}
