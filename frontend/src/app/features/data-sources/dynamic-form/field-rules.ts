import { FieldDescriptor } from '@core/api/connection-models';

/**
 * State and rules of the generic settings form (connection settings and per-table import settings). Values are
 * kept in the shape the inputs need (text as strings, lists as one value per line, key-value pairs as rows) and
 * converted to the API's shape by {@link toPayload}. Visibility follows the server: a field is shown when the
 * field named in `showWhen` (decided earlier in the list, default filled in) has one of the listed values.
 */

export interface KeyValueRow {
  key: string;
  value: string;
}

export type FieldValue = string | boolean | KeyValueRow[] | File | null;
export type FormValues = Readonly<Record<string, FieldValue>>;

/** A stored secret is kept, replaced ('change') or removed ('clear'); a secret not stored yet is always 'change'. */
export type SecretMode = 'keep' | 'change' | 'clear';

export interface SecretState {
  stored: boolean;
  mode: SecretMode;
}

export type SecretStates = Readonly<Record<string, SecretState>>;
export type FieldErrors = Readonly<Record<string, string>>;

export interface FormPayload {
  config: Record<string, unknown>;
  secrets: Record<string, string>;
  clearSecrets: string[];
}

const MAX_TEXT = 4000;

/** The input value of one field from a stored setting (or its default). */
export function initialValue(field: FieldDescriptor, raw: unknown): FieldValue {
  const value = raw === undefined || raw === null ? field.defaultValue : raw;
  switch (field.kind) {
    case 'boolean':
      return value === true || value === 'true';
    case 'list':
      return Array.isArray(value) ? value.map(String).join('\n') : typeof value === 'string' ? value : '';
    case 'keyvalue':
      return value && typeof value === 'object' && !Array.isArray(value)
        ? Object.entries(value as Record<string, unknown>).map(([key, v]) => ({ key, value: v === null || v === undefined ? '' : String(v) }))
        : [];
    case 'file':
      return null;
    default:
      return value === undefined || value === null ? '' : String(value);
  }
}

/** Form values for a list of fields from stored settings. Secrets always start empty (they are never returned). */
export function initialValues(fields: readonly FieldDescriptor[], config: Readonly<Record<string, unknown>> = {}): FormValues {
  const values: Record<string, FieldValue> = {};
  for (const f of fields) {
    values[f.name] = f.secret ? '' : initialValue(f, config[f.name]);
  }
  return values;
}

/** Per secret field: whether a value is stored (then kept unless changed), from the connection's `secretsSet`. */
export function secretStates(fields: readonly FieldDescriptor[], secretsSet: Readonly<Record<string, boolean>> | null = null): SecretStates {
  const states: Record<string, SecretState> = {};
  for (const f of fields.filter((d) => d.secret)) {
    const stored = !!secretsSet?.[f.name];
    states[f.name] = { stored, mode: stored ? 'keep' : 'change' };
  }
  return states;
}

export function isBlank(value: FieldValue | undefined): boolean {
  if (value === null || value === undefined) return true;
  if (typeof value === 'string') return value.trim() === '';
  if (Array.isArray(value)) return value.every((row) => !row.key.trim() && !row.value.trim());
  return false;
}

/** The value a showWhen condition compares with: the input, else the default; null when there is none. */
function conditionValue(field: FieldDescriptor, value: FieldValue | undefined): string | null {
  if (typeof value === 'boolean') return String(value);
  if (typeof value === 'string' && value.trim() !== '') return value;
  const fallback = field.defaultValue;
  return fallback === null || fallback === undefined || fallback === '' ? null : String(fallback);
}

/** Names of the fields that apply now, in order (hidden fields are neither shown, validated nor sent). */
export function visibleNames(fields: readonly FieldDescriptor[], values: FormValues): Set<string> {
  const decided = new Map<string, string | null>();
  const visible = new Set<string>();
  const shows = (f: FieldDescriptor) => {
    if (!f.showWhen) return true;
    const other = decided.get(f.showWhen.field);
    return other !== undefined && other !== null && f.showWhen.equals.includes(other);
  };
  for (const f of fields.filter((d) => !d.secret)) {
    if (!shows(f)) continue;
    visible.add(f.name);
    decided.set(f.name, conditionValue(f, values[f.name]));
  }
  for (const f of fields.filter((d) => d.secret)) {
    if (shows(f)) visible.add(f.name);
  }
  return new Set(fields.filter((f) => visible.has(f.name)).map((f) => f.name));
}

function hasDefault(field: FieldDescriptor): boolean {
  return field.defaultValue !== null && field.defaultValue !== undefined && field.defaultValue !== '';
}

function numberError(field: FieldDescriptor, text: string): string | null {
  if (!/^-?\d{1,18}$/.test(text.trim())) return 'Enter a whole number.';
  const n = Number(text);
  const min = field.min ?? null;
  const max = field.max ?? null;
  if ((min !== null && n < min) || (max !== null && n > max)) {
    if (min !== null && max !== null) return `Enter a number from ${min} to ${max}.`;
    return min !== null ? `Enter ${min} or more.` : `Enter ${max} or less.`;
  }
  return null;
}

function keyValueError(rows: KeyValueRow[]): string | null {
  const used = rows.filter((r) => r.key.trim() || r.value.trim());
  if (used.some((r) => !r.key.trim())) return 'Every entry needs a name.';
  const keys = used.map((r) => r.key.trim());
  if (new Set(keys).size !== keys.length) return 'Names must be unique.';
  if (used.some((r) => /[\r\n]/.test(r.value))) return 'Values must fit on one line.';
  return null;
}

function secretError(field: FieldDescriptor, value: FieldValue | undefined, state: SecretState | undefined): string | null {
  if (state?.stored && state.mode === 'keep') return null;
  if (state?.stored && state.mode === 'clear') return field.required ? `${field.label} is required: enter a new value or keep the stored one.` : null;
  if (field.required && isBlank(value)) return `Enter the ${field.label.toLowerCase()}.`;
  return typeof value === 'string' && value.length > MAX_TEXT ? 'This is too long.' : null;
}

/** Problems with the visible fields, by field name; empty when the form can be sent. */
export function validate(fields: readonly FieldDescriptor[], values: FormValues, secrets: SecretStates = {}): FieldErrors {
  const visible = visibleNames(fields, values);
  const errors: Record<string, string> = {};
  for (const f of fields.filter((d) => visible.has(d.name))) {
    const value = values[f.name];
    let error: string | null = null;
    if (f.secret) {
      error = secretError(f, value, secrets[f.name]);
    } else if (f.kind === 'file') {
      error = f.required && !(value instanceof File) ? 'Choose a file.' : null;
    } else if (isBlank(value)) {
      error = f.required && !hasDefault(f) && f.kind !== 'boolean' ? `${f.label} is required.` : null;
    } else if (f.kind === 'number') {
      error = numberError(f, String(value));
    } else if (f.kind === 'keyvalue') {
      error = keyValueError(value as KeyValueRow[]);
    } else if (typeof value === 'string' && value.length > MAX_TEXT) {
      error = 'This is too long.';
    } else if (f.kind === 'select' && f.options.length && !f.options.some((o) => o.value === value)) {
      error = `Choose one of the ${f.label.toLowerCase()} options.`;
    }
    if (error) errors[f.name] = error;
  }
  return errors;
}

function configValue(field: FieldDescriptor, value: FieldValue | undefined): unknown {
  switch (field.kind) {
    case 'boolean':
      return value === true;
    case 'number':
      return isBlank(value) ? undefined : Number(String(value).trim());
    case 'list': {
      const items = String(value ?? '')
        .split(/\r?\n/)
        .map((s) => s.trim())
        .filter(Boolean);
      return items.length ? items : undefined;
    }
    case 'keyvalue': {
      const rows = ((value as KeyValueRow[] | null) ?? []).filter((r) => r.key.trim());
      return rows.length ? Object.fromEntries(rows.map((r) => [r.key.trim(), r.value])) : undefined;
    }
    case 'textarea':
      return isBlank(value) ? undefined : String(value);
    default:
      return isBlank(value) ? undefined : String(value).trim();
  }
}

/**
 * The request parts: visible non-secret settings in `config`; secrets typed in `secrets` (never in config); stored
 * secrets marked for removal in `clearSecrets`. Kept secrets and blank values are left out; files never go in.
 */
export function toPayload(fields: readonly FieldDescriptor[], values: FormValues, secrets: SecretStates = {}): FormPayload {
  const visible = visibleNames(fields, values);
  const payload: FormPayload = { config: {}, secrets: {}, clearSecrets: [] };
  for (const f of fields.filter((d) => visible.has(d.name) && d.kind !== 'file')) {
    const value = values[f.name];
    if (f.secret) {
      const state = secrets[f.name];
      if (state?.stored && state.mode === 'clear') payload.clearSecrets.push(f.name);
      else if ((!state?.stored || state.mode === 'change') && typeof value === 'string' && value !== '') payload.secrets[f.name] = value;
      continue;
    }
    const converted = configValue(f, value);
    if (converted !== undefined) payload.config[f.name] = converted;
  }
  return payload;
}
