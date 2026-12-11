// Wave 6: relationships, graph, lineage, profiling and failed objects. Mirrors backend com.easybi.graph.*,
// com.easybi.profile.* and com.easybi.catalog.FailedObjectController. Dates are ISO-8601 strings.
import { Dataset, DatasetValidation } from './models';

// ---- Relationships (/api/relationships) -------------------------------------------------------------------------

export type RelCardinality = 'MANY_TO_ONE' | 'ONE_TO_ONE' | 'ONE_TO_MANY' | 'MANY_TO_MANY';
export type RelMethod =
  | 'DATABASE_CONSTRAINT'
  | 'VIEW_LINEAGE'
  | 'NAME_INFERENCE'
  | 'VALUE_PROFILE'
  | 'AI_SUGGESTION'
  | 'HUMAN_DEFINED';
export type RelState = 'VERIFIED' | 'PENDING_REVIEW' | 'REJECTED' | 'INFERRED';

export const REL_CARDINALITIES: readonly RelCardinality[] = ['MANY_TO_ONE', 'ONE_TO_ONE', 'ONE_TO_MANY', 'MANY_TO_MANY'];
export const REL_METHODS: readonly RelMethod[] = [
  'DATABASE_CONSTRAINT',
  'VIEW_LINEAGE',
  'NAME_INFERENCE',
  'VALUE_PROFILE',
  'AI_SUGGESTION',
  'HUMAN_DEFINED',
];
export const REL_STATES: readonly RelState[] = ['PENDING_REVIEW', 'VERIFIED', 'INFERRED', 'REJECTED'];

export interface RelEnd {
  tableId: number;
  canonicalId: string;
  schema: string;
  table: string;
  columns: string[];
  /** False when the table is gone from the catalog. */
  active: boolean;
}

export interface RelationshipItem {
  id: number;
  key: string;
  connectionKey: string;
  source: RelEnd;
  target: RelEnd;
  cardinality: RelCardinality;
  method: RelMethod;
  confidence: number;
  state: RelState;
  /** Free-form facts behind the relationship (rule, constraint, types, competing targets…). */
  evidence: Record<string, unknown> | null;
  constraintName: string | null;
  note: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface RelationshipPage {
  items: RelationshipItem[];
  page: number;
  size: number;
  total: number;
}

export interface RelationshipQuery {
  /** `ALL` lists every state (the default without a state is every state too). */
  state?: RelState | 'ALL' | null;
  /** Search on schema.table and column names. */
  q?: string | null;
  method?: RelMethod | null;
  tableId?: number | null;
  schemaId?: number | null;
  connectionId?: number | null;
  minConfidence?: number | null;
  includeRemoved?: boolean;
  page?: number;
  size?: number;
}

export interface RelationshipCreate {
  sourceTableId: number;
  sourceColumns: string[];
  targetTableId: number;
  targetColumns: string[];
  cardinality: RelCardinality;
  note?: string | null;
}

export interface RelationshipPatch {
  sourceColumns?: string[];
  targetColumns?: string[];
  cardinality?: RelCardinality;
}

// ---- Graph (/api/graph) -----------------------------------------------------------------------------------------

export type GraphSource = 'NEO4J' | 'POSTGRES';
export type LineageType = 'TABLE' | 'COLUMN' | 'DATASET' | 'REPORT' | 'DASHBOARD';

export interface GraphSync {
  id: number;
  mode: 'FULL' | 'PARTITION';
  partitions: string[];
  status: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'SKIPPED';
  triggeredBy: string;
  startedAt: string;
  finishedAt: string | null;
  nodesWritten: number | null;
  edgesWritten: number | null;
  nodesRemoved: number | null;
  edgesRemoved: number | null;
  error: string | null;
}

export interface GraphStatus {
  enabled: boolean;
  available: boolean;
  error: string | null;
  scopeSchemas: string[];
  lastSync: GraphSync | null;
  lastSuccessfulSync: GraphSync | null;
  counts: { nodes: Record<string, number>; edges: Record<string, number> } | null;
  recentFailures: GraphSync[];
}

export interface JoinHop {
  fromTableId: number;
  fromTable: string;
  toTableId: number;
  toTable: string;
  relationshipId: number;
  relationshipKey: string;
  fromColumns: string[];
  toColumns: string[];
  cardinality: RelCardinality;
  state: RelState;
  method: RelMethod;
  confidence: number;
  verified: boolean;
}

export interface JoinPath {
  hops: JoinHop[];
  verified: boolean;
}

export interface JoinPathResult {
  fromTableId: number;
  toTableId: number;
  found: boolean;
  path: JoinPath | null;
  ambiguous: boolean;
  alternatives: JoinPath[];
  includesPending: boolean;
  source: GraphSource;
}

/** Node kinds as the graph names them (labels). */
export type NodeKind = 'Table' | 'Column' | 'Dataset' | 'Report' | 'Dashboard' | 'Schema' | 'Database' | string;

export interface GraphNode {
  uid: string;
  kind: NodeKind;
  id: number | null;
  name: string;
  properties: Record<string, unknown>;
}

export interface GraphEdge {
  type: string;
  from: string;
  to: string;
  properties: Record<string, unknown>;
}

export interface LineageResult {
  root: GraphNode;
  upstream: GraphNode[];
  downstream: GraphNode[];
  edges: GraphEdge[];
  truncated: boolean;
  source: GraphSource;
}

export interface ImpactResult {
  root: GraphNode;
  views: GraphNode[];
  datasets: GraphNode[];
  reports: GraphNode[];
  dashboards: GraphNode[];
  truncated: boolean;
  source: GraphSource;
}

export interface Neighbourhood {
  root: GraphNode;
  nodes: GraphNode[];
  edges: GraphEdge[];
  truncated: boolean;
}

// ---- Datasets: unverified joins (additive to DatasetDetail and Validation) ---------------------------------------

export interface UnverifiedJoin {
  alias: string;
  parentAlias: string;
  parentTableId: number;
  parentTable: string;
  parentColumns: string[];
  tableId: number;
  table: string;
  columns: string[];
  cardinality: string | null;
  relationship: string | null;
  relationshipId: number | null;
  relationshipState: RelState | null;
  /** EQUALITY for key joins; RANGE and CROSS joins can never be verified (absent from older servers). */
  kind?: 'EQUALITY' | 'RANGE' | 'CROSS';
  /** For RANGE and CROSS joins: the join conditions in words. */
  conditions?: string[];
}

export type DatasetWithJoins = Dataset & { unverifiedJoins?: UnverifiedJoin[] };
export type ValidationWithJoins = DatasetValidation & { unverifiedJoins?: UnverifiedJoin[] };

// ---- Failed objects (/api/catalog/failed-objects) ----------------------------------------------------------------

export type FailedStage = 'SCHEMA_ACCESS' | 'PRIVILEGES' | 'VIEW_DEFINITION' | 'COLUMNS' | 'VIEW_LINEAGE';
export type FailedStatusFilter = 'FAILED' | 'RESOLVED' | 'ALL';

export interface FailedObject {
  id: number;
  /** The connection to retry on (wave 7b). */
  connectionId: number;
  connectionKey: string;
  canonicalId: string;
  objectType: 'SCHEMA' | 'TABLE' | 'VIEW';
  schema: string | null;
  name: string | null;
  stage: FailedStage;
  reason: string | null;
  status: 'FAILED' | 'RESOLVED';
  attempts: number;
  lastFailedScanId: number | null;
  firstFailedAt: string;
  lastFailedAt: string;
  resolvedAt: string | null;
}

export interface RetryResult {
  id: number;
  objects: number;
}

// ---- Profiling (/api/profiles) -----------------------------------------------------------------------------------

export type ProfileJobStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | string;

export interface ProfileJob {
  id: number;
  connectionKey: string;
  schemaId: number | null;
  tableId: number | null;
  status: ProfileJobStatus;
  triggeredBy: string;
  totalTables: number | null;
  processed: number | null;
  failed: number | null;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
}

export type ProfileNote = 'POLICY' | 'HIGH_CARDINALITY' | 'UNSUPPORTED_TYPE' | 'NOT_ORDERABLE' | string;

export interface TopValue {
  value: string | null;
  count: number;
}

export interface ColumnProfile {
  column: string;
  dataType: string;
  nullCount: number | null;
  /** 0–100. */
  nullPct: number | null;
  distinctCount: number | null;
  distinctEstimate: number | null;
  min: string | null;
  max: string | null;
  topValues: TopValue[] | null;
  notes: ProfileNote[];
}

export interface TableProfile {
  tableId: number;
  schema: string;
  table: string;
  sampleRows: number;
  sampled: boolean;
  rowEstimate: number | null;
  columnsTotal: number;
  columnsProfiled: number;
  profiledAt: string;
  millis: number;
  columns: ColumnProfile[];
}
