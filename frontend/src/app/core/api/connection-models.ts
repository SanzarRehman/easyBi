import { ScanJob } from './models';

// ---- Data source connections (/api/connections, PLATFORM_ADMIN and DATA_ADMIN only) ---------------------------

export type ConnectorCategory = 'DATABASE' | 'FILE' | 'ONLINE';
export type ConnectorCapability = 'LIVE_QUERY' | 'IMPORT' | 'REFRESH_SCHEDULE';
export type ConnectorTypeId = 'POSTGRESQL' | 'MYSQL' | 'SQLSERVER' | 'CSV' | 'EXCEL' | 'REST_API' | 'DATABASE_COPY' | string;

/** The companion connection that holds copies of a live database's tables (import mode); EasyBI creates it. */
export const DATABASE_COPY = 'DATABASE_COPY';

export type FieldKind = 'text' | 'textarea' | 'number' | 'password' | 'select' | 'boolean' | 'list' | 'keyvalue' | 'file';

export interface FieldOption {
  value: string;
  label: string;
}

/** Shown (and validated) only when setting `field` has one of `equals`. */
export interface FieldCondition {
  field: string;
  equals: string[];
}

/** One setting of a connector type; forms are rendered from these, never hard-coded per type. */
export interface FieldDescriptor {
  name: string;
  label: string;
  kind: FieldKind;
  required: boolean;
  defaultValue: unknown;
  help: string | null;
  options: FieldOption[];
  /** Stored encrypted and write-only: sent in `secrets`, never in `config`, never returned. */
  secret: boolean;
  showWhen: FieldCondition | null;
  advanced: boolean;
  min: number | null;
  max: number | null;
}

/** GET /api/connections/types. `available` is false (with a reason) when the server cannot use the type now. */
export interface ConnectorType {
  type: ConnectorTypeId;
  displayName: string;
  description: string;
  category: ConnectorCategory;
  capabilities: ConnectorCapability[];
  available: boolean;
  unavailableReason: string | null;
  fields: FieldDescriptor[];
  tableFields: FieldDescriptor[];
}

export type ConnectionStatus = 'ACTIVE' | 'DISABLED' | 'ERROR';
export type ConnectionOrigin = 'API' | 'PROPERTIES';

/** Scan job as embedded in a connection (`connectionKey` names the scanned connection). */
export type ConnectionScan = ScanJob & { connectionKey?: string | null };

export interface ConnectionView {
  id: number;
  key: string;
  name: string;
  type: ConnectorTypeId;
  typeDisplayName: string;
  category: ConnectorCategory;
  capabilities: ConnectorCapability[];
  status: ConnectionStatus;
  origin: ConnectionOrigin;
  /** False for the source configured on the server (origin PROPERTIES): only name and status can change. */
  editable: boolean;
  config: Record<string, unknown>;
  /** Per secret setting: whether a value is stored. */
  secretsSet: Record<string, boolean>;
  tableCount: number;
  datasetCount: number;
  lastScan: ConnectionScan | null;
  lastTestedAt: string | null;
  lastTestOk: boolean | null;
  lastError: string | null;
  createdBy: string | null;
  createdAt: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface CreateConnectionRequest {
  name: string;
  key?: string | null;
  type: ConnectorTypeId;
  config: Record<string, unknown>;
  secrets: Record<string, string>;
}

/** Every part optional; `config` replaces all non-secret settings; an omitted secret keeps its stored value. */
export interface UpdateConnectionRequest {
  name?: string;
  config?: Record<string, unknown>;
  secrets?: Record<string, string>;
  clearSecrets?: string[];
  status?: 'ACTIVE' | 'DISABLED';
}

export interface TestConnectionRequest {
  type: ConnectorTypeId;
  config: Record<string, unknown>;
  secrets: Record<string, string>;
  /** Lets an edit be tested without retyping stored secrets. */
  connectionId?: number | null;
}

export interface TestResult {
  ok: boolean;
  millis: number;
  serverVersion: string | null;
  message: string | null;
}

// ---- Imports (CSV, Excel, REST API) -----------------------------------------------------------------------------

export type ImportColumnType = 'INTEGER' | 'NUMBER' | 'DATE' | 'TIMESTAMP' | 'BOOLEAN' | 'TEXT';
export const IMPORT_COLUMN_TYPES: readonly ImportColumnType[] = ['TEXT', 'INTEGER', 'NUMBER', 'DATE', 'TIMESTAMP', 'BOOLEAN'];

/** A column as it will be imported; `format` is the date pattern used, if any. */
export interface ImportColumn {
  name: string;
  sourceName: string;
  type: ImportColumnType;
  format: string | null;
  nullable: boolean;
}

/** First rows as read (raw text) with the inferred columns; `detected` reports e.g. delimiter and encoding. */
export interface ImportPreview {
  columns: ImportColumn[];
  rows: (string | null)[][];
  detected: Record<string, unknown> | null;
}

/** `previewError` is set (and `preview` null) when the default options cannot read the file. */
export interface UploadView {
  uploadId: string;
  fileName: string;
  sizeBytes: number;
  sheets: string[] | null;
  preview: ImportPreview | null;
  previewError: string | null;
}

/** Overrides one inferred column, matched by `sourceName`. */
export interface ColumnRequest {
  sourceName: string;
  name?: string | null;
  type?: ImportColumnType | null;
  format?: string | null;
  skip?: boolean | null;
}

export interface FileImportRequest {
  tableName: string;
  options: Record<string, unknown>;
  columns: ColumnRequest[];
}

export type RefreshFrequency = 'MANUAL' | 'HOURLY' | 'DAILY' | 'WEEKLY';
export type WeekDay = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

/** `time` HH:mm (DAILY, WEEKLY; HOURLY uses its minutes), `day` for WEEKLY. */
export interface ScheduleRequest {
  frequency: RefreshFrequency;
  time: string | null;
  day: WeekDay | null;
}

export interface ScheduleView extends ScheduleRequest {
  nextRunAt: string | null;
  schedulable: boolean;
  timeZone: string | null;
}

export interface ApiImportRequest {
  tableName: string;
  request: Record<string, unknown>;
  columns: ColumnRequest[];
  schedule: ScheduleRequest | null;
}

export type RunStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED';
export type RunTrigger = 'UPLOAD' | 'MANUAL' | 'SCHEDULED';

export interface ImportRun {
  id: number;
  connectionId: number;
  tableName: string;
  trigger: RunTrigger;
  status: RunStatus;
  rowsLoaded: number | null;
  millis: number | null;
  error: string | null;
  startedBy: string | null;
  startedAt: string;
  finishedAt: string | null;
}

export interface ImportedColumnSpec {
  sourceName: string;
  name: string;
  type: ImportColumnType;
  format: string | null;
}

export interface ImportedTable {
  id: number;
  tableName: string;
  /** CSV, EXCEL, API, or DATABASE for a copy of a live table. */
  sourceKind: string;
  sourceName: string | null;
  rowCount: number | null;
  columns: ImportedColumnSpec[];
  options: Record<string, unknown> | null;
  schedule: ScheduleView | null;
  lastRefreshAt: string | null;
  lastStatus: RunStatus | null;
  lastError: string | null;
  canonicalId: string | null;
  catalogTableId: number | null;
  createdAt: string | null;
  updatedAt: string | null;
}

/** Upload progress events of POST /{id}/files. */
export type UploadEvent = { kind: 'progress'; loaded: number; total: number | null } | { kind: 'done'; upload: UploadView };

// ---- Import mode: copies of live database tables (/api/connections/{id}/copy) ----------------------------------

/** One copied table. Refresh, schedule, delete and runs go through the copy connection's usual endpoints. */
export interface CopiedTable {
  tableName: string;
  sourceTableId: number;
  sourceSchema: string;
  sourceTable: string;
  rowLimit: number | null;
  /** The source had more rows than the limit: the copy is an arbitrary subset. */
  truncated: boolean;
  sizeBytes: number | null;
  rowCount: number | null;
  lastRefreshAt: string | null;
  lastStatus: RunStatus | null;
  lastError: string | null;
  schedule: ScheduleView | null;
  canonicalId: string | null;
  catalogTableId: number | null;
}

export interface CopyLimits {
  defaultRowLimit: number;
  maxRowLimit: number;
  maxTotalMb: number;
  usedMb: number;
}

/** GET /api/connections/{id}/copy (400 for a connection that is not a live database). */
export interface CopyOverview {
  connectionId: number;
  /** Null before the first copy. */
  copyConnectionId: number | null;
  copyConnectionKey: string | null;
  tables: CopiedTable[];
  limits: CopyLimits;
}

export interface CopyTableRequest {
  sourceTableId: number;
  tableName?: string | null;
  rowLimit?: number | null;
  schedule?: ScheduleRequest | null;
}
