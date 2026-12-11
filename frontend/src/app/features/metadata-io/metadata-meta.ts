import { ImportCounts, METADATA_ARTIFACTS, MetadataArtifact, PlanAction, PlanRow } from '@core/api/metadata-io-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { IconName } from '@shared/components/icon/icons';

/** The server's default upload limit (easybi.metadata.max-import-mb); the API does not expose the configured value. */
export const DEFAULT_MAX_IMPORT_MB = 20;
export const DEFAULT_MAX_IMPORT_ROWS = 10_000;

export interface ArtifactMeta {
  label: string;
  icon: IconName;
  description: string;
  /** File extensions an import accepts. */
  extensions: readonly string[];
  formats: string;
  /** Where the imported objects live in the app. */
  link: string;
}

export const ARTIFACT_META: Record<MetadataArtifact, ArtifactMeta> = {
  GLOSSARY: {
    label: 'Glossary',
    icon: 'book',
    description: 'Domains, terms with synonyms, and their mappings to tables, columns and datasets.',
    extensions: ['.xlsx', '.csv'],
    formats: 'Excel workbook (.xlsx) or CSV',
    link: '/glossary',
  },
  CATALOG: {
    label: 'Catalog annotations',
    icon: 'database',
    description: 'Business descriptions of tables and columns, and the glossary terms mapped to them.',
    extensions: ['.xlsx'],
    formats: 'Excel workbook (.xlsx)',
    link: '/catalog',
  },
  RELATIONSHIPS: {
    label: 'Relationships',
    icon: 'link',
    description: 'How tables join. Imported rows become verified, hand-defined relationships.',
    extensions: ['.csv'],
    formats: 'CSV',
    link: '/catalog/relationships',
  },
  BUNDLE: {
    label: 'Environment bundle',
    icon: 'archive',
    description: 'Spaces, datasets, reports, dashboards, the glossary and access rules, to move a setup between environments.',
    extensions: ['.json'],
    formats: 'EasyBI bundle (.json)',
    link: '/workspaces',
  },
};

export function isArtifact(value: unknown): value is MetadataArtifact {
  return METADATA_ARTIFACTS.includes(value as MetadataArtifact);
}

/** `?artifact=` as an artifact, or null. */
export function artifactParam(value: unknown): MetadataArtifact | null {
  return isArtifact(value) ? value : null;
}

export const ACTION_META: Record<PlanAction, { label: string; badge: string; icon: IconName; count: keyof ImportCounts }> = {
  CREATE: { label: 'Create', badge: 'success', icon: 'plus', count: 'create' },
  UPDATE: { label: 'Update', badge: 'info', icon: 'edit', count: 'update' },
  UNCHANGED: { label: 'Unchanged', badge: 'outline', icon: 'check', count: 'unchanged' },
  CONFLICT: { label: 'Conflict', badge: 'warning', icon: 'alert', count: 'conflict' },
  ERROR: { label: 'Error', badge: 'danger', icon: 'x-circle', count: 'error' },
};

/** Why a file cannot be imported as this artifact (checked before uploading), or null. */
export function fileProblem(file: File, artifact: MetadataArtifact): string | null {
  const name = file.name.toLowerCase();
  if (name.endsWith('.xls')) return 'Old Excel files (.xls) cannot be read. Save the file as an Excel workbook (.xlsx) and try again.';
  const meta = ARTIFACT_META[artifact];
  if (!meta.extensions.some((ext) => name.endsWith(ext))) return `${meta.label} imports take ${meta.formats}; “${file.name}” is not one.`;
  if (file.size === 0) return 'The file is empty.';
  return null;
}

/** A friendly message for a failed import request (the server's own detail when it sent one). */
export function importErrorMessage(error: unknown, artifact: MetadataArtifact): string {
  if (error instanceof ApiError) {
    if (error.status === 403) {
      return artifact === 'BUNDLE'
        ? 'Only platform administrators can import environment bundles.'
        : `You do not have permission to import ${ARTIFACT_META[artifact].label.toLowerCase()}. Data stewards and administrators can.`;
    }
    if (error.status === 413 && !error.problem?.detail) {
      return `The file is larger than the import limit (${DEFAULT_MAX_IMPORT_MB} MB unless your administrator changed it).`;
    }
  }
  return errorMessage(error);
}

/** A friendly message for a failed export. */
export function exportErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 403 && !error.problem?.detail) return 'You do not have permission to export this.';
  return errorMessage(error);
}

/** Every row is UNCHANGED: applying would do nothing. */
export function nothingToChange(counts: ImportCounts | null | undefined): boolean {
  return !!counts && counts.total > 0 && counts.unchanged === counts.total;
}

/** Rows that block an apply (unless skipErrors). */
export function blockingRows(counts: ImportCounts | null | undefined): number {
  return counts ? counts.conflict + counts.error : 0;
}

/** Rows an apply would write. */
export function changingRows(counts: ImportCounts | null | undefined): number {
  return counts ? counts.create + counts.update : 0;
}

/** Errors first, then conflicts, then the rest in file order. */
export function sortPlan(rows: readonly PlanRow[]): PlanRow[] {
  const rank = (a: PlanAction) => (a === 'ERROR' ? 0 : a === 'CONFLICT' ? 1 : 2);
  return rows
    .map((row, index) => ({ row, index }))
    .sort((a, b) => rank(a.row.action) - rank(b.row.action) || a.index - b.index)
    .map((x) => x.row);
}

export interface PlanFilter {
  /** Empty: every action. */
  actions: readonly PlanAction[];
  text: string;
}

/** Rows matching the action chips and the text (sheet, object type, reference, reason or changed field). */
export function filterPlan(rows: readonly PlanRow[], f: PlanFilter): PlanRow[] {
  const text = f.text.trim().toLowerCase();
  return rows.filter(
    (r) =>
      (!f.actions.length || f.actions.includes(r.action)) &&
      (!text || [r.sheet, r.objectType, r.ref, r.reason ?? '', ...r.changes].some((v) => v.toLowerCase().includes(text))),
  );
}

/** "3 to create, 1 to update, 2 unchanged" (only the non-zero parts). */
export function countsSentence(counts: ImportCounts, applied = false): string {
  const parts: string[] = [];
  if (counts.create) parts.push(`${counts.create} ${applied ? 'created' : 'to create'}`);
  if (counts.update) parts.push(`${counts.update} ${applied ? 'updated' : 'to update'}`);
  if (counts.unchanged) parts.push(`${counts.unchanged} unchanged`);
  if (counts.conflict) parts.push(`${counts.conflict} ${counts.conflict === 1 ? 'conflict' : 'conflicts'}`);
  if (counts.error) parts.push(`${counts.error} ${counts.error === 1 ? 'error' : 'errors'}`);
  return parts.length ? parts.join(', ') : 'No rows';
}

/**
 * The key the server derives from a name when it has not sent one (lower case, accents folded, anything else
 * becomes `_`, starting with a letter, at most 40 characters). Keys are unique, so a clash gets `_2` on the server,
 * and renaming keeps the old key: a derived key is only a best guess.
 */
export function derivedKey(name: string, maxLength = 40): string {
  let s = name
    .toLowerCase()
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  if (!s || !/^[a-z]/.test(s)) s = 'x_' + s;
  return s.slice(0, maxLength).replace(/_+$/, '');
}

/** Keys typed by hand, separated by commas, spaces or new lines. */
export function parseKeys(text: string): string[] {
  return [...new Set(text.split(/[\s,]+/).map((k) => k.trim()).filter(Boolean))];
}
