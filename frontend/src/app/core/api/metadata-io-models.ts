/** Metadata import and export (`/api/metadata/**`): files in and out, dry runs, plans and the import history. */

export type MetadataArtifact = 'GLOSSARY' | 'CATALOG' | 'RELATIONSHIPS' | 'KNOWLEDGE' | 'BUNDLE';
export const METADATA_ARTIFACTS: readonly MetadataArtifact[] = ['GLOSSARY', 'CATALOG', 'RELATIONSHIPS', 'KNOWLEDGE', 'BUNDLE'];

export type MetadataFormat = 'XLSX' | 'CSV' | 'JSON';
/** DRY_RUN: the full plan, nothing kept. APPLY: the plan carried out in one transaction. */
export type ImportMode = 'DRY_RUN' | 'APPLY';
export type ImportStatus = 'SUCCEEDED' | 'FAILED';

/** What happens to one row of the file. CONFLICT: clashes with what exists; ERROR: invalid or refers to something missing. */
export type PlanAction = 'CREATE' | 'UPDATE' | 'UNCHANGED' | 'CONFLICT' | 'ERROR';
export const PLAN_ACTIONS: readonly PlanAction[] = ['CREATE', 'UPDATE', 'UNCHANGED', 'CONFLICT', 'ERROR'];

/**
 * One row of a plan. `sheet`: the XLSX sheet, "csv" or the bundle section; `row`: 1-based under the header (bundle:
 * the position in its list); `ref`: the object by stable references; `changes`: the fields an UPDATE changes.
 */
export interface PlanRow {
  sheet: string;
  row: number;
  objectType: string;
  ref: string;
  action: PlanAction;
  reason: string | null;
  changes: string[];
}

export interface ImportCounts {
  total: number;
  create: number;
  update: number;
  unchanged: number;
  conflict: number;
  error: number;
}

/** An import attempt; `applied`: the changes were committed; `error`: why the import as a whole did not apply. */
export interface ImportJob {
  id: number;
  artifact: MetadataArtifact;
  format: MetadataFormat;
  mode: ImportMode;
  status: ImportStatus;
  applied: boolean;
  fileName: string | null;
  fileSize: number;
  fileSha256: string | null;
  options: Record<string, unknown> | null;
  counts: ImportCounts;
  error: string | null;
  username: string;
  startedAt: string;
  finishedAt: string | null;
  plan: PlanRow[];
}

/** A job in the history list: without its plan, options and checksum. */
export type ImportJobSummary = Omit<ImportJob, 'fileSha256' | 'options' | 'plan'>;

export interface ImportOptions {
  mode: ImportMode;
  skipErrors?: boolean;
  /** Glossary and bundle: new and changed terms approved on import (stewards). */
  asApproved?: boolean;
  /** Bundle: workspace members too. */
  includeMembers?: boolean;
  /** Knowledge pack: the key of the connection to apply it to, when not the one it was exported from. */
  connection?: string | null;
}

export type ImportEvent = { kind: 'progress'; loaded: number; total: number | null } | { kind: 'done'; job: ImportJob };

export type BundleSection = 'GLOSSARY' | 'VIRTUAL_TABLES' | 'WORKSPACES' | 'DATASETS' | 'REPORTS' | 'DASHBOARDS' | 'ACCESS';
export const BUNDLE_SECTIONS: readonly BundleSection[] = ['GLOSSARY', 'VIRTUAL_TABLES', 'WORKSPACES', 'DATASETS', 'REPORTS', 'DASHBOARDS', 'ACCESS'];

/** GET /api/metadata/imports/limits (importers): the configured upload and row limits. */
export interface ImportLimits {
  maxImportMb: number;
  maxImportRows: number;
  maxExportRows: number;
}

export type RelationshipExportState = 'VERIFIED' | 'PENDING_REVIEW' | 'INFERRED' | 'REJECTED' | 'ALL';

export interface BundleExportRequest {
  sections: readonly BundleSection[];
  /** Workspace keys; empty means every workspace the caller can see. */
  workspaces: readonly string[];
  includeMembers: boolean;
}

/** A downloaded file with the name the server gave it. */
export interface DownloadedFile {
  blob: Blob;
  fileName: string;
}
