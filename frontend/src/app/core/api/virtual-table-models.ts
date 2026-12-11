// Custom SQL tables (/api/virtual-tables, wave 7b). Mirrors com.easybi.virtualtable.VirtualTableApi.

export type VirtualTableStatus = 'OK' | 'SOURCE_CHANGED' | 'ERROR';

/** The schema custom SQL tables live in, in the catalog, datasets and policies. */
export const VIRTUAL_SCHEMA = 'easybi_virtual';
/** Catalog object type of a custom SQL table. */
export const VIRTUAL_OBJECT_TYPE = 'VIRTUAL';
/** `name` must match this (as table names do). */
export const VIRTUAL_NAME_PATTERN = /^[a-z][a-z0-9_]{0,62}$/;
export const VIRTUAL_SQL_MAX = 20_000;
export const VIRTUAL_DESCRIPTION_MAX = 2000;

/** A column as discovered: `dataType` is the catalog type (integer, numeric, text, date, timestamp…). */
export interface VirtualColumn {
  name: string;
  dataType: string;
  nullable: boolean;
}

/** What changed in the last refresh that found a difference; `changed` lists columns whose type changed. */
export interface VirtualDrift {
  added: string[];
  removed: string[];
  changed: string[];
}

export interface VirtualTableView {
  id: number;
  connectionId: number;
  connectionKey: string;
  connectionName: string;
  name: string;
  description: string | null;
  sql: string;
  status: VirtualTableStatus;
  columns: VirtualColumn[];
  drift: VirtualDrift | null;
  lastError: string | null;
  checkedAt: string | null;
  catalogTableId: number | null;
  schema: string;
  datasetCount: number;
  /** Tables the SQL reads that have row or column policies: those policies do not apply inside the SQL. */
  warnings: string[];
  createdBy: string | null;
  createdAt: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

/** POST /validate: the columns the SQL returns, the tables it reads (`schema.table`) and warnings. */
export interface VirtualValidation {
  columns: VirtualColumn[];
  tables: string[];
  warnings: string[];
}

export interface VirtualTableCreate {
  connectionId: number;
  name: string;
  description?: string | null;
  sql: string;
}

/** The name never changes; a missing `sql` keeps the current one (checked again). */
export interface VirtualTableUpdate {
  description?: string | null;
  sql?: string;
}
