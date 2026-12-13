import { AskClarification } from './ai-admin-models';
// TypeScript shapes of the EasyBI REST API. Mirrors the Java records in backend/src/main/java/com/easybi/**.
// Dates are ISO-8601 strings (OffsetDateTime). Keep this file in sync when the backend changes a record.

import { MatchedTerm } from './glossary-models';

// ---- Identity ---------------------------------------------------------------------------------------------------

export const ALL_ROLES = [
  'PLATFORM_ADMIN',
  'DATA_ADMIN',
  'DATA_STEWARD',
  'BI_DEVELOPER',
  'ANALYST',
  'VIEWER',
  'AUDITOR',
] as const;

export type Role = (typeof ALL_ROLES)[number];

export type AuthMode = 'OIDC' | 'LOCAL';

/** GET /api/auth/config */
export interface AuthConfig {
  mode: AuthMode;
  loginUrl: string | null;
}

/** GET /api/auth/me, POST /api/auth/login */
export interface Me {
  id: number;
  username: string;
  displayName: string | null;
  roles: Role[];
}

/** POST /api/auth/logout */
export interface LogoutResult {
  redirectUrl: string | null;
}

/** GET /api/admin/users */
export interface UserView {
  id: number;
  username: string;
  displayName: string | null;
  enabled: boolean;
  roles: Role[];
  createdAt: string;
}

export interface CreateUserRequest {
  username: string;
  displayName?: string | null;
  password: string;
  roles: Role[];
}

export interface IdResponse {
  id: number;
}

/** GET /api/users/directory: enabled users, for people pickers. */
export interface DirectoryUser {
  id: number;
  username: string;
  displayName: string | null;
}

// ---- Catalog ----------------------------------------------------------------------------------------------------

export type ObjectType = 'TABLE' | 'VIEW' | 'MATERIALIZED_VIEW' | 'FOREIGN_TABLE' | 'PARTITIONED_TABLE' | string;

export interface ScanJob {
  id: number;
  type: ScanType;
  status: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | string;
  triggeredBy: string;
  startedAt: string;
  finishedAt: string | null;
  sourceVersion: string | null;
  schemas: number | null;
  tables: number | null;
  columns: number | null;
  added: number | null;
  changed: number | null;
  removed: number | null;
  unchanged: number | null;
  error: string | null;
  /** Key of the scanned connection (wave 5). */
  connectionKey?: string | null;
  connectionId?: number | null;
  connectionName?: string | null;
  connectionType?: string | null;
}

export type ScanType = 'FULL' | 'INCREMENTAL';

/** `tableId` is the catalog id of a TABLE change (kept for removed tables too); null for schemas. */
export interface ScanChange {
  objectType: 'TABLE' | 'SCHEMA' | string;
  canonicalId: string;
  changeType: 'ADDED' | 'CHANGED' | 'REMOVED' | string;
  occurredAt: string;
  tableId?: number | null;
}

export interface CatalogOverview {
  schemas: number;
  tables: number;
  views: number;
  columns: number;
  foreignKeys: number;
  aiDescribed: number;
  lastScan: ScanJob | null;
}

export interface SchemaView {
  id: number;
  name: string;
  comment: string | null;
  tables: number;
  views: number;
  /** The data connection the object belongs to (wave 5; null only for orphaned catalog rows). */
  connectionId?: number | null;
  connectionName?: string | null;
  connectionType?: string | null;
  /** The connection's key (wave 7b): exports refer to connections by key. */
  connectionKey?: string | null;
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
}

/** Review state of an AI description: NONE, SUGGESTED (unreviewed), APPROVED or REJECTED. */
export type AiDescriptionStatus = 'NONE' | 'SUGGESTED' | 'APPROVED' | 'REJECTED';

/** `comment` comes from the database; `aiDescription` is AI-written text whose review state is `aiStatus`. */
export interface TableSummary {
  id: number;
  schema: string;
  name: string;
  objectType: ObjectType;
  comment: string | null;
  aiDescription: string | null;
  rowEstimate: number | null;
  columnCount: number;
  schemaId?: number;
  aiStatus?: AiDescriptionStatus | null;
  /** The data connection the object belongs to (wave 5; null only for orphaned catalog rows). */
  connectionId?: number | null;
  connectionName?: string | null;
  connectionType?: string | null;
}

export interface ColumnView {
  id: number;
  name: string;
  ordinal: number;
  dataType: string;
  nullable: boolean;
  defaultValue: string | null;
  comment: string | null;
  aiDescription: string | null;
  primaryKey: boolean;
  foreignKey: boolean;
  aiStatus?: AiDescriptionStatus | null;
}

export type ConstraintType = 'PRIMARY_KEY' | 'UNIQUE' | 'FOREIGN_KEY' | 'CHECK' | string;

/** For foreign keys, `refTableId` is null when the referenced table is outside the scanned schemas. */
export interface ConstraintView {
  name: string;
  type: ConstraintType;
  columns: string[];
  refTableCanonicalId: string | null;
  refTableId: number | null;
  refColumns: string[] | null;
  definition: string | null;
}

export interface IndexView {
  name: string;
  unique: boolean;
  primary: boolean;
  columns: string[];
  definition: string | null;
}

/** A foreign key in another table pointing at this one. */
export interface RelationshipView {
  constraintName: string;
  tableId: number;
  schema: string;
  table: string;
  columns: string[];
  refColumns: string[];
}

export interface TableDetail {
  table: TableSummary;
  canonicalId: string;
  status: string;
  viewDefinition: string | null;
  sizeBytes: number | null;
  aiStatus: string | null;
  discoveredAt: string | null;
  updatedAt: string | null;
  lastScannedAt: string | null;
  columns: ColumnView[];
  constraints: ConstraintView[];
  indexes: IndexView[];
  referencedBy: RelationshipView[];
}

export interface TableHit {
  id: number;
  schema: string;
  name: string;
  objectType: ObjectType;
  description: string | null;
  rowEstimate: number | null;
  columnCount: number;
  score: number;
  /** `description` is the comment, else the AI text; these give them separately. */
  comment?: string | null;
  aiDescription?: string | null;
  aiStatus?: AiDescriptionStatus | null;
  /** The data connection the object belongs to (wave 5; null only for orphaned catalog rows). */
  connectionId?: number | null;
  connectionName?: string | null;
  connectionType?: string | null;
  /** The approved glossary term this hit was found through (wave 6). */
  matchedTerm?: MatchedTerm | null;
}

export interface ColumnHit {
  id: number;
  name: string;
  dataType: string;
  tableId: number;
  schema: string;
  table: string;
  connectionId?: number | null;
  connectionName?: string | null;
  matchedTerm?: MatchedTerm | null;
}

export interface SearchResult {
  query: string;
  tables: TableHit[];
  columns: ColumnHit[];
  /** Approved glossary terms whose name or a synonym occurs in the query (wave 6). */
  terms?: MatchedTerm[];
}

// ---- Data preview -----------------------------------------------------------------------------------------------

export interface PreviewColumn {
  name: string;
  dataType: string;
  masked: boolean;
}

export interface AppliedFilter {
  column: string;
  attribute: string;
  allowedValues: number;
}

export type CellValue = string | number | boolean | null;

export interface Preview {
  tableId: number;
  schema: string;
  table: string;
  columns: PreviewColumn[];
  hiddenColumns: string[];
  rowFilters: AppliedFilter[];
  noRows: boolean;
  noRowsReason: string | null;
  rows: CellValue[][];
  rowLimit: number;
  elapsedMillis: number;
}

// ---- Source -----------------------------------------------------------------------------------------------------

export interface SourceHealth {
  sourceId: string;
  reachable: boolean;
  readOnly: boolean;
  version: string | null;
  responseMillis: number;
  error: string | null;
}

export interface SourceView {
  health: SourceHealth;
  includeSchemas: string[];
  excludeSchemas: string[];
  maxPoolSize: number;
  statementTimeoutSeconds: number;
}

// ---- Workspaces -------------------------------------------------------------------------------------------------

export type MemberRole = 'ADMIN' | 'CONTRIBUTOR' | 'VIEWER';
export const MEMBER_ROLES: readonly MemberRole[] = ['ADMIN', 'CONTRIBUTOR', 'VIEWER'];

export interface WorkspaceView {
  id: number;
  name: string;
  description: string | null;
  createdBy: string;
  createdAt: string;
  myRole: MemberRole | null;
  memberCount: number;
  /** Stable key (wave 7b; bundles refer to spaces by key). Optional so older fixtures still type-check. */
  key?: string;
  // Wave 4 (spaces): optional so older fixtures still type-check.
  color?: SpaceColor | null;
  icon?: SpaceIcon | null;
  datasetCount?: number;
  reportCount?: number;
  dashboardCount?: number;
  favorite?: boolean;
  updatedAt?: string;
}

export interface MemberView {
  userId: number;
  username: string;
  displayName: string | null;
  role: MemberRole;
  addedAt: string;
}

export interface WorkspaceDetail {
  workspace: WorkspaceView;
  members: MemberView[];
}

// ---- Data access ------------------------------------------------------------------------------------------------

export type AttributeSource = 'CLAIM' | 'MANUAL';

export interface Attribute {
  id: number;
  name: string;
  description: string | null;
  sourceType: AttributeSource;
  claimPath: string | null;
  valuePrefix: string | null;
  updatedAt: string;
}

export interface AttributeRequest {
  name: string;
  description: string | null;
  sourceType: AttributeSource;
  claimPath: string | null;
  valuePrefix: string | null;
}

/** Keys of valuesByAttribute are attribute ids (JSON object keys, so strings). */
export interface UserValues {
  userId: number;
  username: string;
  valuesByAttribute: Record<string, string[]>;
}

export type ColumnAction = 'HIDE' | 'MASK_FULL' | 'MASK_LAST4';
export const COLUMN_ACTIONS: readonly ColumnAction[] = ['HIDE', 'MASK_FULL', 'MASK_LAST4'];

export interface RowPolicy {
  id: number;
  tableId: number;
  schema: string;
  table: string;
  column: string;
  attributeId: number;
  attributeName: string;
  exemptRoles: Role[];
  enabled: boolean;
  description: string | null;
  createdBy: string;
  updatedAt: string;
}

export interface ColumnPolicy {
  id: number;
  tableId: number;
  schema: string;
  table: string;
  column: string;
  action: ColumnAction;
  exemptRoles: Role[];
  enabled: boolean;
  description: string | null;
  createdBy: string;
  updatedAt: string;
}

export interface RowPolicyRequest {
  tableId: number;
  column: string;
  attributeId: number;
  exemptRoles: Role[];
  enabled: boolean;
  description: string | null;
}

export interface ColumnPolicyRequest {
  tableId: number;
  column: string;
  action: ColumnAction;
  exemptRoles: Role[];
  enabled: boolean;
  description: string | null;
}

export interface PlannedColumn {
  name: string;
  dataType: string;
  action: ColumnAction | null;
  masked?: boolean;
}

export interface RowFilter {
  column: string;
  attribute: string;
  values: string[];
}

/** GET /api/access/effective */
export interface TableAccessPlan {
  tableId: number;
  schema: string;
  table: string;
  columns: PlannedColumn[];
  hiddenColumns: string[];
  rowFilters: RowFilter[];
  noRows: boolean;
  noRowsReason: string | null;
}

// ---- Errors -----------------------------------------------------------------------------------------------------

/** RFC 9457 problem detail, as returned by the backend for every error. */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  /** Machine-readable problems (queries, formulas, dataset formulas). */
  errors?: ApiFieldError[];
}

/**
 * One problem of a query or formula request. `path` points into the request (`measures[0].modifier`, `having[1]`,
 * `topN`, `calculatedFields[2].expression`); `field` is the calculated field whose formula holds it; `position` and
 * `length` are 0-based offsets in that formula (null outside formulas).
 */
export interface ApiFieldError {
  code: string;
  message: string;
  path: string | null;
  field: string | null;
  position: number | null;
  length: number | null;
}

// ---- Semantic layer: datasets (/api/datasets) --------------------------------------------------------------------

export type DatasetStatus = 'DRAFT' | 'PUBLISHED';
/** FULL keeps unmatched rows of both tables; CROSS pairs every row with every row of a small table. */
export type JoinType = 'INNER' | 'LEFT' | 'FULL' | 'CROSS';
/** How a range condition compares: `parent <op> child`, or BETWEEN `child.start <= parent < child.end`. */
export type RangeOperator = 'BETWEEN' | 'LT' | 'LTE' | 'GT' | 'GTE';
export type Cardinality = 'MANY_TO_ONE' | 'ONE_TO_MANY' | 'ONE_TO_ONE';
export type Relationship = 'FOREIGN_KEY' | 'MANUAL';
export type FieldRole = 'DIMENSION' | 'MEASURE';
export type Aggregation = 'NONE' | 'SUM' | 'AVG' | 'MIN' | 'MAX' | 'COUNT' | 'COUNT_DISTINCT';
export type FieldFormat = 'NUMBER' | 'CURRENCY' | 'PERCENT' | 'DATE' | 'TEXT';
export type FieldDataType = 'NUMBER' | 'DATE' | 'TIMESTAMP' | 'BOOLEAN' | 'TEXT';
export type FieldAccess = 'VISIBLE' | 'MASKED' | 'HIDDEN';
export type JoinDirection = 'OUTGOING' | 'INCOMING';

export const JOIN_TYPES: readonly JoinType[] = ['LEFT', 'INNER'];
/** Every join type a hand-declared join can use. */
export const MANUAL_JOIN_TYPES: readonly JoinType[] = ['LEFT', 'INNER', 'FULL', 'CROSS'];
export const RANGE_OPERATORS: readonly RangeOperator[] = ['BETWEEN', 'LT', 'LTE', 'GT', 'GTE'];
export const CARDINALITIES: readonly Cardinality[] = ['MANY_TO_ONE', 'ONE_TO_MANY', 'ONE_TO_ONE'];
export const FIELD_ROLES: readonly FieldRole[] = ['DIMENSION', 'MEASURE'];
export const AGGREGATIONS: readonly Aggregation[] = ['NONE', 'SUM', 'AVG', 'MIN', 'MAX', 'COUNT', 'COUNT_DISTINCT'];
export const FIELD_FORMATS: readonly FieldFormat[] = ['NUMBER', 'CURRENCY', 'PERCENT', 'DATE', 'TEXT'];

export interface JoinColumn {
  parentColumn: string;
  childColumn: string;
}

/**
 * A non-equality join condition between columns (numbers, or dates and timestamps). BETWEEN uses `childEndColumn`:
 * the end is exclusive unless `endInclusive`, and an empty end is open-ended.
 */
export interface RangeCondition {
  parentColumn: string;
  operator: RangeOperator;
  childColumn: string;
  childEndColumn?: string | null;
  endInclusive?: boolean | null;
}

export interface DatasetListItem {
  id: number;
  workspaceId: number;
  workspaceName: string;
  name: string;
  description: string | null;
  status: DatasetStatus;
  baseTableId: number;
  baseTable: string;
  tableCount: number;
  fieldCount: number;
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
}

export interface DatasetTable {
  alias: string;
  tableId: number;
  schema: string;
  table: string;
  /** False when the table no longer exists in the catalog. */
  active: boolean;
  parentAlias: string | null;
  joinType: JoinType | null;
  cardinality: Cardinality | null;
  relationship: Relationship | null;
  constraintName: string | null;
  joinColumns: JoinColumn[];
  /** Range conditions of the join (absent from older servers). */
  rangeConditions?: RangeCondition[];
}

export interface DatasetField {
  name: string;
  tableAlias: string;
  column: string;
  label: string;
  description: string | null;
  role: FieldRole;
  aggregation: Aggregation;
  format: FieldFormat;
  dataType: FieldDataType;
  sourceType: string;
  columnExists: boolean;
  access: FieldAccess;
}

/** ROW: computed per row (a dimension, or aggregated as a measure); AGGREGATE: computed over groups. */
export type CalculationKind = 'ROW' | 'AGGREGATE';

/** A calculated field of a dataset as the caller sees it (GET /api/datasets/{id}, POST /validate). */
export interface CalculatedFieldView {
  name: string;
  label: string;
  description: string | null;
  expression: string;
  role: FieldRole;
  aggregation: Aggregation;
  format: FieldFormat;
  /** null when the formula no longer checks (`error` is set). */
  dataType: FieldDataType | null;
  kind: CalculationKind | null;
  references: string[];
  /** HIDDEN when the formula uses a field the caller may not use. */
  access: FieldAccess;
  error: ApiFieldError | null;
}

/** A calculated field in a dataset request; role, aggregation and format default from the formula. */
export interface CalculatedFieldRequest {
  name: string;
  label?: string | null;
  description?: string | null;
  expression: string;
  role?: FieldRole | null;
  aggregation?: Aggregation | null;
  format?: FieldFormat | null;
}

export interface Dataset {
  id: number;
  workspaceId: number;
  name: string;
  description: string | null;
  status: DatasetStatus;
  revision: number;
  myRole: MemberRole | null;
  tables: DatasetTable[];
  fields: DatasetField[];
  warnings: string[];
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
  publishedBy: string | null;
  publishedAt: string | null;
  /** Formulas stored with the dataset (wave 7; absent from older servers). */
  calculatedFields?: CalculatedFieldView[];
  /** Drill paths over dimension fields (absent from older servers). */
  hierarchies?: DatasetHierarchy[];
}

/** A named drill path of 2–6 dimension fields, coarsest first (Category → Subcategory → Product). */
export interface DatasetHierarchy {
  name: string;
  levels: string[];
}

/** A column of a catalog table as the dataset builder suggests it (GET /api/datasets/suggest). */
export interface SuggestedField {
  name: string;
  column: string;
  label: string;
  role: FieldRole;
  aggregation: Aggregation;
  format: FieldFormat;
  dataType: FieldDataType;
  sourceType: string;
}

export interface SuggestedJoin {
  tableId: number;
  schema: string;
  table: string;
  alias: string;
  direction: JoinDirection;
  constraintName: string;
  joinColumns: JoinColumn[];
  cardinality: Cardinality;
  joinType: JoinType;
  fields: SuggestedField[];
}

export interface DatasetSuggestion {
  tableId: number;
  schema: string;
  table: string;
  objectType: ObjectType;
  rowEstimate: number | null;
  alias: string;
  fields: SuggestedField[];
  joins: SuggestedJoin[];
}

export interface DatasetTableRequest {
  alias?: string | null;
  tableId: number;
  parentAlias?: string | null;
  joinType?: JoinType | null;
  cardinality?: Cardinality | null;
  joinColumns?: JoinColumn[] | null;
  /** INNER or LEFT joins only; sent only when there are some. */
  rangeConditions?: RangeCondition[] | null;
}

export interface DatasetFieldRequest {
  name?: string | null;
  tableAlias: string;
  column: string;
  label?: string | null;
  description?: string | null;
  role?: FieldRole | null;
  aggregation?: Aggregation | null;
  format?: FieldFormat | null;
}

export interface DatasetRequest {
  workspaceId: number;
  name: string;
  description: string | null;
  /** Parents first; the first table is the base. */
  tables: DatasetTableRequest[];
  /** null = every column with suggested names, roles and aggregations. */
  fields: DatasetFieldRequest[] | null;
  /** On PUT: null (or absent) keeps the current ones, [] removes them all. At most 200. */
  calculatedFields?: CalculatedFieldRequest[] | null;
  /** On PUT: null (or absent) keeps the current ones, [] removes them all. At most 20. */
  hierarchies?: DatasetHierarchy[] | null;
}

/** POST /api/datasets/validate */
export interface DatasetValidation {
  tables: DatasetTable[];
  fields: DatasetField[];
  warnings: string[];
  calculatedFields?: CalculatedFieldView[];
  hierarchies?: DatasetHierarchy[];
}

/** GET /api/datasets/{id}/fields/{field}/values */
export interface FieldValues {
  field: string;
  values: CellValue[];
  truncated: boolean;
  masked: boolean;
}

// ---- Query (/api/query) -----------------------------------------------------------------------------------------

export type TimeGrain = 'DAY' | 'WEEK' | 'MONTH' | 'QUARTER' | 'YEAR';
export const TIME_GRAINS: readonly TimeGrain[] = ['DAY', 'WEEK', 'MONTH', 'QUARTER', 'YEAR'];
export type QueryAggregation = Exclude<Aggregation, 'NONE'>;
export const QUERY_AGGREGATIONS: readonly QueryAggregation[] = ['SUM', 'AVG', 'MIN', 'MAX', 'COUNT', 'COUNT_DISTINCT'];

export type FilterOperator =
  | 'EQ'
  | 'NEQ'
  | 'GT'
  | 'GTE'
  | 'LT'
  | 'LTE'
  | 'IN'
  | 'NOT_IN'
  | 'BETWEEN'
  | 'CONTAINS'
  | 'STARTS_WITH'
  | 'IS_NULL'
  | 'IS_NOT_NULL'
  | 'RELATIVE_DATE';

export const RELATIVE_PERIODS = [
  'TODAY',
  'YESTERDAY',
  'LAST_7_DAYS',
  'LAST_30_DAYS',
  'LAST_90_DAYS',
  'LAST_12_MONTHS',
  'THIS_WEEK',
  'THIS_MONTH',
  'THIS_QUARTER',
  'THIS_YEAR',
  'PREVIOUS_WEEK',
  'PREVIOUS_MONTH',
  'PREVIOUS_QUARTER',
  'PREVIOUS_YEAR',
] as const;
export type RelativePeriod = (typeof RELATIVE_PERIODS)[number];

export type FilterValue = string | number | boolean;
export type SortDirection = 'ASC' | 'DESC';

export interface QueryDimension {
  field: string;
  timeGrain?: TimeGrain | null;
}

export const MODIFIER_TYPES = [
  'PERCENT_OF_TOTAL',
  'RUNNING_TOTAL',
  'RANK',
  'DENSE_RANK',
  'MOVING_AVERAGE',
  'PREVIOUS_PERIOD_VALUE',
  'PREVIOUS_PERIOD_DIFFERENCE',
  'PREVIOUS_PERIOD_PERCENT_CHANGE',
  'LAST_YEAR_VALUE',
  'LAST_YEAR_DIFFERENCE',
  'LAST_YEAR_PERCENT_CHANGE',
] as const;
export type ModifierType = (typeof MODIFIER_TYPES)[number];

/**
 * "Show value as": a window calculation over the aggregated rows. `along` (running total, moving average, period
 * comparisons; defaults server-side to the single date dimension, else the single dimension), `partitionBy`
 * (percent of total and ranks), `periods` (moving average, 2–366), `direction` (ranks; DESC = largest is 1).
 */
export interface MeasureModifier {
  type: ModifierType;
  along?: string | null;
  partitionBy?: string[] | null;
  periods?: number | null;
  direction?: SortDirection | null;
}

export interface QueryMeasure {
  /** null + COUNT counts rows. */
  field?: string | null;
  aggregation?: QueryAggregation | null;
  modifier?: MeasureModifier | null;
}

/** An ad hoc formula, usable by name in this query only. */
export interface QueryCalculatedField {
  name: string;
  expression: string;
  label?: string | null;
  format?: FieldFormat | null;
}

export type HavingOperator = 'EQ' | 'NEQ' | 'GT' | 'GTE' | 'LT' | 'LTE' | 'BETWEEN' | 'IN' | 'NOT_IN' | 'IS_NULL' | 'IS_NOT_NULL';

/** A condition on an aggregated value: `field` is a measure result column (or a field with `aggregation`). */
export interface QueryHaving {
  field: string | null;
  aggregation?: QueryAggregation | null;
  operator: HavingOperator;
  values: FilterValue[];
}

export type TopDirection = 'TOP' | 'BOTTOM';

/** Keep the first `n` (1–1000) rows by a measure, overall or per `partitionBy` group; `others` folds the rest. */
export interface QueryTopN {
  field: string | null;
  aggregation?: QueryAggregation | null;
  n: number;
  direction?: TopDirection | null;
  partitionBy?: string[] | null;
  others?: boolean | null;
}

export interface QueryFilter {
  field: string;
  operator: FilterOperator;
  values: FilterValue[];
}

export interface QuerySort {
  /** A field of the query or a result column name. */
  field: string;
  direction?: SortDirection | null;
}

export interface QueryDefinition {
  datasetId: number;
  dimensions: QueryDimension[];
  measures: QueryMeasure[];
  filters: QueryFilter[];
  sort: QuerySort[];
  limit?: number | null;
  /** Ad hoc formulas (at most 50). Optional: older definitions have none. */
  calculatedFields?: QueryCalculatedField[] | null;
  /** Conditions on aggregated values (at most 20). */
  having?: QueryHaving[] | null;
  topN?: QueryTopN | null;
  /** Subtotals and grand totals computed by the server (MATRIX, TABLE with totals). Optional. */
  totals?: QueryTotals | null;
}

/**
 * Groupings to aggregate the measures by, besides the rows: each lists dimensions of the query (result column
 * names); `[]` is the grand total. At most 12. Each runs as its own secured query, so totals of averages, distinct
 * counts and ratios are right.
 */
export interface QueryTotals {
  groupings: string[][];
}

/** The measures aggregated by `groupedBy` only, in the main result's column layout (other dimensions null). */
export interface QueryTotalRows {
  groupedBy: string[];
  rows: CellValue[][];
  truncated: boolean;
}

export interface ResultColumn {
  name: string;
  label: string;
  role: FieldRole;
  dataType: FieldDataType;
  format: FieldFormat;
  masked: boolean;
  field: string | null;
  aggregation: QueryAggregation | null;
  timeGrain: TimeGrain | null;
  /** Set on measure columns that a modifier computes. */
  modifier?: ModifierType | null;
}

export interface AppliedRowFilter {
  table: string;
  column: string;
  attribute: string;
  allowedValues: string[] | null;
  allowedValueCount: number;
}

export interface AppliedSecurity {
  rowFilters: AppliedRowFilter[];
  maskedFields: string[];
  noRows: boolean;
  noRowsReason: string | null;
}

export interface QueryResult {
  datasetId: number;
  columns: ResultColumn[];
  /** Rows in column order: numbers and booleans as JSON, dates and text as strings. */
  rows: CellValue[][];
  rowCount: number;
  truncated: boolean;
  warnings: string[];
  appliedSecurity: AppliedSecurity;
  /** Only for administrators. */
  sql: string | null;
  elapsedMillis: number;
  executedAt: string;
  /** Only when the query asked for `totals`. */
  totals?: QueryTotalRows[] | null;
}

/** POST /api/query/validate: the columns the query would return; nothing runs. */
export interface QueryValidation {
  datasetId: number;
  columns: ResultColumn[];
  warnings: string[];
  appliedSecurity: AppliedSecurity;
}

/** POST /api/query/explain (BI developers and admins): the exact SQL and bound parameters. */
export interface QueryExplain extends QueryValidation {
  dialect: string;
  sql: string;
  params: Record<string, unknown>;
}

export type QueryRunStatus = 'SUCCESS' | 'NO_ROWS' | 'DENIED' | 'FAILED';

export interface QueryHistoryEntry {
  id: number;
  executedAt: string;
  username: string;
  datasetId: number | null;
  reportId: number | null;
  dashboardId: number | null;
  definitionHash: string;
  status: QueryRunStatus;
  rowCount: number | null;
  elapsedMillis: number | null;
  errorMessage: string | null;
}

// ---- Reports (/api/reports) -------------------------------------------------------------------------------------

export const VISUAL_TYPES = [
  'TABLE',
  'BAR',
  'COLUMN',
  'LINE',
  'AREA',
  'PIE',
  'DONUT',
  'KPI',
  'STACKED_BAR',
  'SCATTER',
  'COMBO',
  'MATRIX',
  'GAUGE',
  'FUNNEL',
  'TREEMAP',
  'WATERFALL',
  'HEATMAP',
  'MAP',
] as const;
export type VisualType = (typeof VISUAL_TYPES)[number];

/** `options` is owned by the frontend: see shared/charts/visual-options.ts (versioned, `v: 1`). */
export interface VisualSpec {
  type: VisualType;
  options: Record<string, unknown>;
}

export interface ReportListItem {
  id: number;
  workspaceId: number;
  workspaceName: string;
  name: string;
  description: string | null;
  datasetId: number;
  visualType: VisualType;
  latestVersionNo: number;
  publishedVersionNo: number | null;
  unpublishedChanges: boolean;
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
  publishedAt: string | null;
}

export interface ReportVersion {
  id: number;
  versionNo: number;
  name: string;
  description: string | null;
  datasetId: number;
  visual: VisualSpec;
  query: QueryDefinition;
  note: string | null;
  createdBy: string;
  createdAt: string;
  published: boolean;
}

export interface Report {
  id: number;
  workspaceId: number;
  myRole: MemberRole | null;
  version: ReportVersion;
  latestVersionNo: number;
  publishedVersionNo: number | null;
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
  publishedBy: string | null;
  publishedAt: string | null;
}

export interface VersionSummary {
  id: number;
  versionNo: number;
  name: string;
  note: string | null;
  createdBy: string;
  createdAt: string;
  published: boolean;
  latest: boolean;
}

export interface ReportRequest {
  workspaceId: number;
  name: string;
  description: string | null;
  datasetId: number;
  visual: VisualSpec;
  query: QueryDefinition;
  note: string | null;
}

export type VersionSelector = 'LATEST' | 'PUBLISHED';

export interface RunRequest<F> {
  filters?: F[] | null;
  version?: VersionSelector | number | null;
}

/**
 * A drill: the report's dimension on `field` grouped by `timeGrain` (a date), or replaced by the level `level` of the
 * dataset hierarchy `hierarchy`. The period or values drilled into go in filters.
 */
export interface ReportDrill {
  field: string;
  timeGrain?: TimeGrain | null;
  hierarchy?: string | null;
  level?: string | null;
}

/** GET /api/reports/{id}/drillthrough-targets: a report a point can drill through to. */
export interface DrillThroughTarget {
  reportId: number;
  name: string;
  description: string | null;
  datasetId: number;
  visualType: VisualType;
  /** The clicked values of these fields become the target's filters. */
  fields: string[];
  /** The filters active where the point was clicked go along too. */
  keepAllFilters: boolean;
}

export interface ReportRunRequest extends RunRequest<QueryFilter> {
  drill?: ReportDrill | null;
}

/** POST /api/reports/{id}/details: distinct rows of every visible field, the report's filters AND these, ≤ 500. */
export interface ReportDetailsRequest {
  filters?: QueryFilter[] | null;
  version?: VersionSelector | null;
  limit?: number | null;
}

/** A cross-filter selection made on one dashboard tile: AND-ed into every other tile whose dataset has the field. */
export interface DashboardCrossFilter {
  sourceTileId: string;
  filters: QueryFilter[];
}

/** A drill on one dashboard tile. */
export interface DashboardTileDrill extends ReportDrill {
  tileId: string;
  filters: QueryFilter[];
}

export interface DashboardRunRequest extends RunRequest<DashboardFilter> {
  crossFilters?: DashboardCrossFilter[] | null;
  drills?: DashboardTileDrill[] | null;
  /** The page to run (default: the first). */
  pageId?: string | null;
}

export interface VersionNoResponse {
  versionNo: number;
}

// ---- Dashboards (/api/dashboards) -------------------------------------------------------------------------------

export type TileType = 'REPORT' | 'TEXT';

export interface DashboardTile {
  id: string;
  type: TileType;
  reportId: number | null;
  /** 12-column grid: x 0–11, w 1–12, x + w ≤ 12, h 1–100. */
  x: number;
  y: number;
  w: number;
  h: number;
  titleOverride: string | null;
  markdown: string | null;
}

/** A dashboard page (tab) with its own tiles. */
export interface DashboardPage {
  id: string;
  name: string;
  tiles: DashboardTile[];
}

/**
 * The pages of a dashboard. Servers return `pages`; `tiles` is the shape before pages (read as one page by
 * `layoutPages`).
 */
export interface DashboardLayout {
  pages?: DashboardPage[];
  tiles?: DashboardTile[];
}

export interface DashboardFilter {
  id: string;
  label: string | null;
  field: string;
  operator: FilterOperator;
  values: FilterValue[];
  /** Dataset ids the filter is limited to; null or empty = every tile whose dataset has the field. */
  appliesTo?: number[] | null;
}

export interface DashboardListItem {
  id: number;
  workspaceId: number;
  workspaceName: string;
  name: string;
  description: string | null;
  tileCount: number;
  latestVersionNo: number;
  publishedVersionNo: number | null;
  unpublishedChanges: boolean;
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
  publishedAt: string | null;
}

export interface DashboardVersion {
  id: number;
  versionNo: number;
  name: string;
  description: string | null;
  layout: DashboardLayout;
  filters: DashboardFilter[];
  note: string | null;
  createdBy: string;
  createdAt: string;
  published: boolean;
}

export interface DashboardReportRef {
  reportId: number;
  available: boolean;
  unavailableReason: string | null;
  name: string | null;
  description: string | null;
  datasetId: number | null;
  versionNo: number | null;
  visual: VisualSpec | null;
  query: QueryDefinition | null;
}

export interface Dashboard {
  id: number;
  workspaceId: number;
  myRole: MemberRole | null;
  version: DashboardVersion;
  latestVersionNo: number;
  publishedVersionNo: number | null;
  reports: DashboardReportRef[];
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
  publishedBy: string | null;
  publishedAt: string | null;
}

export interface DashboardRequest {
  workspaceId: number;
  name: string;
  description: string | null;
  layout: DashboardLayout;
  filters: DashboardFilter[];
  note: string | null;
}

export interface TileResult {
  tileId: string;
  reportId: number;
  result: QueryResult | null;
  errorStatus: number | null;
  error: string | null;
}

export interface DashboardRun {
  dashboardId: number;
  versionNo: number;
  tiles: TileResult[];
  elapsedMillis: number;
  executedAt: string;
}

// ---- AI (wave 2) ------------------------------------------------------------------------------------------------

export type AiProvider = 'OPENAI' | 'GEMINI' | 'OPENAI_COMPATIBLE';
export type AiFeature = 'TABLE_DESCRIPTIONS' | 'ASK' | 'EXPLAIN';

export type AiChannelName = 'INTERACTIVE' | 'METADATA';

/**
 * One AI channel: INTERACTIVE (Ask, Explain) or METADATA (descriptions, glossary drafts, embeddings).
 * `sharedWithInteractive`: the metadata channel is not configured and uses the interactive settings.
 */
export interface AiChannelStatus {
  name: AiChannelName | string;
  enabled: boolean;
  provider: AiProvider | string | null;
  model: string | null;
  embeddingModel: string | null;
  sharedWithInteractive: boolean;
  features: string[];
}

/**
 * GET /api/ai/status. `enabled`: any channel is on. `provider`/`model`: the interactive channel's.
 * `features` lists what this user may use (TABLE_DESCRIPTIONS for admins only). Older backends send no `channels`.
 */
export interface AiStatus {
  enabled: boolean;
  provider: AiProvider | string | null;
  model: string | null;
  features: (AiFeature | string)[];
  channels?: AiChannelStatus[];
}

/** POST /api/ai/ask */
export interface AskRequest {
  workspaceId: number;
  question: string;
  datasetId?: number | null;
  run?: boolean;
  /** Answers a clarification (its `id`): the server asks its question again with option `choice` (0-based). */
  clarificationId?: number | null;
  choice?: number | null;
}

/**
 * POST /api/ai/ask/save: an answer saved in one step. Exactly one of `datasetId` and `proposedDataset`; the proposed
 * dataset is created first (or an earlier save of it in the same conversation is reused). `query.datasetId` is
 * ignored by the server.
 */
export interface AskSaveRequest {
  workspaceId: number;
  datasetId: number | null;
  proposedDataset: DatasetRequest | null;
  /** Replaces the proposal's name; blank keeps it. */
  datasetName: string | null;
  conversationId: number | null;
  reportName: string;
  description: string | null;
  visual: VisualSpec;
  query: QueryDefinition;
  note: string | null;
}

/**
 * EXISTING: the answer's own dataset; CREATED: the proposal was saved; REUSED: an earlier save of it; EXTENDED: the
 * proposal was added to the dataset an AI dashboard build shares between its charts.
 */
export type AskSaveDatasetOutcome = 'EXISTING' | 'CREATED' | 'REUSED' | 'EXTENDED';

export interface AskSaveResponse {
  reportId: number;
  reportName: string;
  datasetId: number;
  datasetName: string;
  dataset: AskSaveDatasetOutcome;
}

/** A query whose dataset may not exist yet (`datasetId` missing when a dataset is proposed). */
export type AskQuery = Omit<QueryDefinition, 'datasetId'> & { datasetId?: number | null };

/**
 * An unsaved report draft. Exactly one of `datasetId` and `proposedDataset` is set. `result` only when the
 * query ran (existing dataset and `run: true`).
 */
export interface AskResponse {
  datasetId: number | null;
  datasetName: string | null;
  proposedDataset: DatasetRequest | null;
  query: AskQuery;
  visual: { type: string; options: unknown };
  title: string | null;
  explanation: string | null;
  assumptions: string[] | null;
  warnings: string[] | null;
  result: QueryResult | null;
  repairRounds: number;
  /**
   * Set when Ask needs a choice first (the tables join in several ways): there is no query then, and `explanation`
   * repeats the question. Null otherwise.
   */
  clarification?: AskClarification | null;
}

/** POST /api/ai/explain: exactly one of `reportId` and `query`. */
export interface ExplainRequest {
  reportId?: number | null;
  query?: QueryDefinition | null;
  question?: string | null;
}

export interface ExplainResponse {
  summary: string;
  highlights: string[];
  caveats: string[];
  rowCount: number;
  /** Rows the model saw (0 when result data is not sent). */
  rowsSent: number;
  dataSent: boolean;
}

/** What sort of table it is (drafted by the AI with the description, reviewed with it). */
export type TableKind = 'FACT' | 'ENTITY' | 'LOOKUP' | 'BRIDGE' | 'HISTORY' | 'CONFIG' | 'TECHNICAL' | 'OTHER';

/** How a column is used in a question. */
export type ColumnRole =
  | 'IDENTIFIER'
  | 'REFERENCE'
  | 'CODE'
  | 'NAME'
  | 'TEXT'
  | 'MEASURE'
  | 'DATE'
  | 'TIMESTAMP'
  | 'FLAG'
  | 'VERSION'
  | 'TECHNICAL'
  | 'OTHER';

/** The meaning of one code value, as seen in the data. */
export interface ValueMeaning {
  value: string;
  meaning: string;
}

export interface ColumnDescription {
  name: string;
  dataType: string;
  comment: string | null;
  aiDescription: string | null;
  aiStatus: AiDescriptionStatus;
  role?: ColumnRole | null;
  unit?: string | null;
  values?: ValueMeaning[];
  reviewedBy?: string | null;
  reviewedAt?: string | null;
}

/** GET /api/ai/descriptions/tables/{id} */
export interface DescriptionView {
  tableId: number;
  schemaId: number;
  schema: string;
  table: string;
  objectType: ObjectType;
  comment: string | null;
  aiDescription: string | null;
  aiStatus: AiDescriptionStatus;
  aiModel: string | null;
  generatedAt: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  kind?: TableKind | null;
  /** What one row is, e.g. "One row per order". */
  grain?: string | null;
  columns: ColumnDescription[];
}

export type ReviewStatus = 'APPROVED' | 'REJECTED';

/** On APPROVED, given fields replace the draft and omitted ones keep it (an empty `values` list clears the codes). */
export interface ColumnReview {
  name: string;
  status: ReviewStatus;
  description?: string | null;
  role?: ColumnRole | null;
  unit?: string | null;
  values?: ValueMeaning[] | null;
}

/**
 * `status` null leaves the table alone (columns only); `columns` omitted applies `status` to every SUGGESTED
 * column; an empty list touches no column.
 */
export interface ReviewRequest {
  status?: ReviewStatus | null;
  description?: string | null;
  kind?: TableKind | null;
  grain?: string | null;
  columns?: ColumnReview[] | null;
}

export type DescriptionJobStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'BUDGET_REACHED';

/** MISSING: tables without an AI description; REFRESH_DRAFTS: those and unreviewed drafts. */
export type DescriptionJobMode = 'MISSING' | 'REFRESH_DRAFTS';

export interface DescriptionJob {
  id: number;
  schemaId: number | null;
  schema: string | null;
  onlyWithoutComment: boolean;
  status: DescriptionJobStatus | string;
  triggeredBy: string;
  totalTables: number;
  processed: number;
  described: number;
  failed: number;
  cancelRequested: boolean;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
  mode?: DescriptionJobMode;
  profileFirst?: boolean;
  tokenBudget?: number | null;
  tokensUsed?: number;
}

export interface DescriptionJobRequest {
  schemaId?: number | null;
  onlyWithoutComment?: boolean;
  mode?: DescriptionJobMode;
  /** Profile tables without a profile before describing them (default true). */
  profileFirst?: boolean;
  /** Stop once the model has used this many tokens (at least 1,000). */
  tokenBudget?: number | null;
}


// ---- Wave 4: Home, conversations, library, spaces, follows, feed, routines -----------------------------------------

export type SpaceColor = 'SLATE' | 'BLUE' | 'TEAL' | 'GREEN' | 'AMBER' | 'ORANGE' | 'RED' | 'PURPLE';
export type SpaceIcon =
  | 'FOLDER'
  | 'CHART'
  | 'DASHBOARD'
  | 'DATABASE'
  | 'USERS'
  | 'BRIEFCASE'
  | 'ROCKET'
  | 'STAR'
  | 'GLOBE'
  | 'SHIELD'
  | 'CART'
  | 'FACTORY';

/** GET /api/workspaces/appearance */
export interface SpaceAppearance {
  colors: SpaceColor[];
  icons: SpaceIcon[];
}

/** PUT /api/workspaces/{id}; null clears colour / icon. */
export interface SpaceUpdate {
  name: string;
  description?: string | null;
  color?: SpaceColor | null;
  icon?: SpaceIcon | null;
}

export type LibraryType = 'DASHBOARD' | 'REPORT' | 'DATASET' | 'CONVERSATION' | 'SPACE';
export type LibraryTab = 'all' | 'recent' | 'favorites' | 'shared';

export interface LibraryItem {
  type: LibraryType;
  id: number;
  name: string;
  description: string | null;
  workspaceId: number | null;
  workspaceName: string | null;
  status: 'DRAFT' | 'PUBLISHED' | null;
  published: boolean | null;
  visualType: VisualType | null;
  updatedAt: string;
  updatedBy: string | null;
  favorite: boolean;
  lastViewedAt: string | null;
}

export interface LibraryQuery {
  tab?: LibraryTab;
  type?: LibraryType | null;
  q?: string | null;
  workspaceId?: number | null;
  page?: number;
  size?: number;
}

export interface ConversationSummary {
  id: number;
  title: string;
  workspaceId: number;
  workspaceName: string;
  questionCount: number;
  lastQuestion: string | null;
  archived: boolean;
  favorite: boolean;
  createdAt: string;
  updatedAt: string;
}

/** An AI answer as stored with a conversation (an AskResponse without the result). */
export type StoredAnswer = Omit<AskResponse, 'result'>;

export interface ConversationMessage {
  id: number;
  role: 'USER' | 'ASSISTANT';
  question: string | null;
  answer: StoredAnswer | null;
  status: 'SUCCESS' | 'FAILED';
  error: string | null;
  createdAt: string;
  /** Only in the response that ran it; re-run `answer.query` for stored messages. */
  result?: QueryResult | null;
  resultError?: string | null;
  /** A USER message answering a clarification: the clarification's id and the option chosen, in words. */
  clarificationId?: number | null;
  choice?: string | null;
  /** The owner's rating of an ASSISTANT answer. */
  feedback?: MessageFeedback | null;
}

export type FeedbackRating = 'UP' | 'DOWN';
export type FeedbackReason = 'WRONG_DATA' | 'WRONG_JOIN' | 'WRONG_FILTER' | 'WRONG_CALCULATION' | 'WRONG_CHART' | 'UNCLEAR' | 'OTHER';

export interface MessageFeedback {
  rating: FeedbackRating;
  reason: FeedbackReason | null;
  comment: string | null;
}

export interface ConversationDetail {
  id: number;
  title: string;
  titleCustom: boolean;
  workspaceId: number;
  workspaceName: string;
  archived: boolean;
  favorite: boolean;
  createdAt: string;
  updatedAt: string;
  messages: ConversationMessage[];
}

export interface ConversationCreate {
  workspaceId: number;
  question: string;
  datasetId?: number | null;
  run?: boolean;
}

export interface ConversationQuery {
  q?: string | null;
  archived?: boolean;
  page?: number;
  size?: number;
}

export type FeedItemType = 'METRIC_CHANGE' | 'METRIC_RECORD' | 'ROUTINE_ALERT' | 'ROUTINE_DIGEST' | 'DAILY_BRIEFING' | 'DATA_REFRESH_FAILED' | 'KNOWLEDGE_CHANGE' | 'DELIVERY_FAILED';
export type FeedSeverity = 'INFO' | 'GOOD' | 'WARNING' | 'CRITICAL';

export interface FeedMetric {
  label: string;
  current: number | null;
  previous: number | null;
  changePct: number | null;
  period: string | null;
}

export interface FeedItem {
  id: number;
  type: FeedItemType;
  title: string;
  body: string | null;
  severity: FeedSeverity;
  reportId: number | null;
  dashboardId: number | null;
  routineId: number | null;
  metric: FeedMetric | null;
  aiGenerated: boolean;
  createdAt: string;
  read: boolean;
}

export interface FeedPage {
  items: FeedItem[];
  nextBefore: number | null;
}

export interface FeedRefresh {
  checked: number;
  created: number;
}

export interface FollowView {
  reportId: number;
  name: string;
  workspaceId: number;
  workspaceName: string;
  followedAt: string;
  lastCheckedAt: string | null;
  lastError: string | null;
}

export interface SuggestedQuestion {
  question: string;
  workspaceId: number;
  datasetId: number | null;
  datasetName: string | null;
}

/** GET /api/home */
export interface HomeView {
  displayName: string;
  greeting: string;
  aiEnabled: boolean;
  suggestedQuestions: SuggestedQuestion[];
  recentConversations: ConversationSummary[];
  favorites: LibraryItem[];
  recentItems: LibraryItem[];
  feedPreview: FeedItem[];
  unreadFeedCount: number;
  spaces: WorkspaceView[];
}

export type RoutineFrequency = 'HOURLY' | 'DAILY' | 'WEEKLY';
export type DayOfWeek = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';
export type ConditionOperator = 'GT' | 'GTE' | 'LT' | 'LTE' | 'CHANGE_PCT_GT' | 'CHANGE_PCT_LT';

export interface RoutineSchedule {
  frequency: RoutineFrequency;
  /** HH:mm; HOURLY uses the minutes only. */
  time: string;
  dayOfWeek?: DayOfWeek | null;
  timezone?: string | null;
}

export interface RoutineCondition {
  /** Result column name of a measure, e.g. row_count or amount__sum. */
  measure: string;
  operator: ConditionOperator;
  threshold: number;
}

export interface RoutineRequest {
  name: string;
  reportId: number;
  schedule: RoutineSchedule;
  condition?: RoutineCondition | null;
  enabled?: boolean;
  /** Also email the alert (routines with a condition only); each recipient is checked on their own data. */
  email?: boolean;
  /** EasyBI users who can read the report (default: the owner); others need edit rights on the workspace. */
  recipientIds?: number[] | null;
}

/** A person who receives an email; `hasEmail`: an address is known (addresses are never shown). */
export interface DeliveryRecipient {
  userId: number;
  username: string;
  displayName: string | null;
  hasEmail: boolean;
}

export interface RoutineView {
  id: number;
  name: string;
  reportId: number;
  reportName: string;
  workspaceId: number;
  schedule: RoutineSchedule;
  condition: RoutineCondition | null;
  enabled: boolean;
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastStatus: 'SUCCESS' | 'FAILED' | null;
  consecutiveFailures: number;
  createdAt: string;
  updatedAt: string;
  email?: boolean;
  recipients?: DeliveryRecipient[];
}

export interface RoutineRun {
  id: number;
  routineId: number;
  trigger: 'SCHEDULED' | 'MANUAL';
  startedAt: string;
  status: 'SUCCESS' | 'FAILED';
  rowCount: number | null;
  millis: number | null;
  conditionMet: boolean | null;
  value: number | null;
  error: string | null;
  /** Alert emails sent by this run (null: email off for the routine). */
  emailsSent?: number | null;
  emailNote?: string | null;
}
