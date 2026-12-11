import { VIRTUAL_NAME_PATTERN, VIRTUAL_OBJECT_TYPE, VIRTUAL_SCHEMA, VirtualDrift, VirtualTableStatus } from '@core/api/virtual-table-models';

/** What each status means, in a sentence for the detail page. */
export const STATUS_HINTS: Readonly<Record<VirtualTableStatus, string>> = {
  OK: 'The SQL ran and returned the columns the catalog knows.',
  SOURCE_CHANGED: 'The SQL now returns different columns than before. The catalog was updated; check the datasets that use this table.',
  ERROR: 'The SQL failed the last time it ran. The catalog keeps the last known columns.',
};

/** Shown wherever custom SQL is written or read: why the policy warnings matter. */
export const POLICY_WARNING =
  'Row and column policies of the tables this SQL reads do not apply inside it. Anyone who can use this custom SQL table sees what the SQL returns. Add matching row and column policies to the custom SQL table itself.';

/** Why a name cannot be used, or null. */
export function nameError(name: string): string | null {
  const n = name.trim();
  if (!n) return 'Enter a name.';
  if (!VIRTUAL_NAME_PATTERN.test(n)) return 'Use lower-case letters, digits and _ (start with a letter, at most 63 characters).';
  return null;
}

/** Catalog objects that are custom SQL tables. */
export function isVirtualObject(objectType: string | null | undefined, schema?: string | null): boolean {
  return objectType === VIRTUAL_OBJECT_TYPE || schema === VIRTUAL_SCHEMA;
}

export function isVirtualSchema(schema: string | null | undefined): boolean {
  return schema === VIRTUAL_SCHEMA;
}

/** "2 added, 1 removed" for a drift, or null when nothing changed. */
export function driftSummary(drift: VirtualDrift | null | undefined): string | null {
  if (!drift) return null;
  const parts = [
    drift.added?.length ? `${drift.added.length} added` : null,
    drift.removed?.length ? `${drift.removed.length} removed` : null,
    drift.changed?.length ? `${drift.changed.length} changed type` : null,
  ].filter(Boolean);
  return parts.length ? parts.join(', ') : null;
}
