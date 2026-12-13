import {
  DATABASE_COPY,
  ConnectionStatus,
  ConnectionView,
  ConnectorCategory,
  ConnectorType,
} from '@core/api/connection-models';
import { IconName } from '@shared/components/icon/icons';

export const CATEGORY_ORDER: readonly ConnectorCategory[] = ['DATABASE', 'FILE', 'ONLINE'];

export const CATEGORY_LABELS: Readonly<Record<ConnectorCategory, string>> = {
  DATABASE: 'Databases',
  FILE: 'Files',
  ONLINE: 'Online services',
};

export const CATEGORY_HINTS: Readonly<Record<ConnectorCategory, string>> = {
  DATABASE: 'Query live: reports always read the latest data. BigQuery and Athena tables are copied in and refreshed on a schedule.',
  FILE: 'Upload a file; EasyBI keeps a copy of its rows in the managed data store.',
  ONLINE: 'Fetch JSON from an HTTP API or read a Google Sheet, on demand or on a schedule.',
};

export type Tone = 'success' | 'warning' | 'danger' | 'info' | 'neutral';

export const STATUS_META: Readonly<Record<ConnectionStatus, { label: string; tone: Tone; icon: IconName }>> = {
  ACTIVE: { label: 'Active', tone: 'success', icon: 'check-circle' },
  DISABLED: { label: 'Disabled', tone: 'neutral', icon: 'pause' },
  ERROR: { label: 'Error', tone: 'danger', icon: 'alert' },
};

export const RUN_TRIGGER_LABELS: Readonly<Record<string, string>> = {
  UPLOAD: 'Upload',
  MANUAL: 'Manual',
  SCHEDULED: 'Scheduled',
};

type HasCapabilities = Pick<ConnectorType | ConnectionView, 'capabilities' | 'category'> & { type?: string | null };

/** Live databases: queried directly, scanned into the catalog. */
export function isLive(c: HasCapabilities): boolean {
  return c.capabilities.includes('LIVE_QUERY');
}

/**
 * How data gets into an import connection: an uploaded file, an API request, or copies of a live database's tables
 * (the `DATABASE_COPY` companion EasyBI creates); null for live sources.
 */
export function importKind(c: HasCapabilities): 'file' | 'api' | 'copy' | null {
  if (!c.capabilities.includes('IMPORT')) return null;
  if (c.type === DATABASE_COPY) return 'copy';
  return c.category === 'FILE' ? 'file' : 'api';
}

/** The type as shown to people ("Database copy" for the companion of copied tables). */
export function typeLabel(c: { type: string; typeDisplayName?: string | null }): string {
  if (c.type === DATABASE_COPY) return 'Database copy';
  return c.typeDisplayName || c.type;
}

/** "Sales DB (copy)" → "Sales DB": the live connection a copy connection was named after. */
export function copySourceName(copyName: string): string {
  return copyName.replace(/\s*\(copy\)\s*$/i, '');
}

export const KEY_PATTERN = /^[a-z][a-z0-9_]{0,39}$/;
export const TABLE_NAME_PATTERN = /^[a-z][a-z0-9_]{0,62}$/;

/** The key the server derives from a name (before it adds _2, _3 … when the key is taken). */
export function deriveKey(name: string): string {
  let base = name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  if (!base) return '';
  if (!/^[a-z]/.test(base)) base = `c_${base}`;
  return base.length > 36 ? base.slice(0, 36).replace(/_+$/, '') : base;
}

/** A valid table or column name made from any text (accents dropped), or '' when nothing usable is left. */
export function sanitizeName(raw: string): string {
  let s = raw
    .normalize('NFD')
    .replace(/\p{M}+/gu, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  if (!s) return '';
  if (!/^[a-z]/.test(s)) s = `c_${s}`;
  return s.length <= 63 ? s : s.slice(0, 63).replace(/_+$/, '');
}

/** "Sales 2024 (final).csv" → "sales_2024_final". */
export function suggestTableName(fileName: string): string {
  const base = fileName.replace(/\.[^.]+$/, '');
  return sanitizeName(base) || 'imported_data';
}

/** Connector types grouped by category (in gallery order), filtered by a search over name, type and description. */
export function groupTypes(types: readonly ConnectorType[], query: string): { category: ConnectorCategory; label: string; types: ConnectorType[] }[] {
  const q = query.trim().toLowerCase();
  const hit = (t: ConnectorType) => !q || [t.displayName, t.type, t.description, CATEGORY_LABELS[t.category]].some((s) => (s ?? '').toLowerCase().includes(q));
  return CATEGORY_ORDER.map((category) => ({
    category,
    label: CATEGORY_LABELS[category],
    types: types.filter((t) => t.category === category && hit(t)),
  })).filter((group) => group.types.length > 0);
}

/** Connections list filter: category ('' = all) and free text over name, key and type. */
export function filterConnections(list: readonly ConnectionView[], category: ConnectorCategory | '', query: string): ConnectionView[] {
  const q = query.trim().toLowerCase();
  return list.filter(
    (c) =>
      (!category || c.category === category) &&
      (!q || [c.name, c.key, c.typeDisplayName, c.type].some((s) => (s ?? '').toLowerCase().includes(q))),
  );
}

/** "340 ms", "1.2 s", "2 min 5 s". */
export function formatMillis(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || Number.isNaN(ms)) return '—';
  if (ms < 1000) return `${Math.round(ms)} ms`;
  if (ms < 60_000) return `${(Math.round(ms / 100) / 10).toLocaleString('en-US')} s`;
  const minutes = Math.floor(ms / 60_000);
  const seconds = Math.round((ms % 60_000) / 1000);
  return seconds ? `${minutes} min ${seconds} s` : `${minutes} min`;
}
