// Test data for the wave 6 graph specs (imported by specs only). Shapes follow backend com.easybi.graph / profile.
import * as echarts from 'echarts';
import { provideEchartsCore } from 'ngx-echarts';
import {
  FailedObject,
  GraphNode,
  GraphStatus,
  GraphSync,
  ImpactResult,
  JoinHop,
  JoinPathResult,
  LineageResult,
  Neighbourhood,
  ProfileJob,
  RelationshipItem,
  RelationshipPage,
  TableProfile,
  UnverifiedJoin,
} from '@core/api/graph-models';

/** ECharts loaded up front: a lazy chunk would time out under fakeAsync's flush(). */
export const ECHARTS = provideEchartsCore({ echarts });

export function rel(patch: Partial<RelationshipItem> = {}): RelationshipItem {
  return {
    id: 48,
    key: 'rel.task.proc_def_id.procdef',
    connectionKey: 'primary',
    source: { tableId: 94, canonicalId: 'primary/s/act_ru_task', schema: 's', table: 'act_ru_task', columns: ['proc_def_id_'], active: true },
    target: { tableId: 78, canonicalId: 'primary/s/act_re_procdef', schema: 's', table: 'act_re_procdef', columns: ['id_'], active: true },
    cardinality: 'MANY_TO_ONE',
    method: 'NAME_INFERENCE',
    confidence: 0.75,
    state: 'PENDING_REVIEW',
    evidence: { rule: 'SAME_NAME_KEY', typesIdentical: true, competingTargets: 1 },
    constraintName: null,
    note: null,
    reviewedBy: null,
    reviewedAt: null,
    createdBy: 'system',
    createdAt: '2026-12-11T08:00:00Z',
    updatedAt: '2026-12-11T08:00:00Z',
    ...patch,
  };
}

export function relPage(items: RelationshipItem[], total = items.length, page = 0, size = 50): RelationshipPage {
  return { items, page, size, total };
}

export function node(uid: string, kind: string, id: number | null, name: string, properties: Record<string, unknown> = {}): GraphNode {
  return { uid, kind, id, name, properties };
}

export const TASK = node('table:primary/s/act_ru_task', 'Table', 94, 'act_ru_task', { schema: 's', objectType: 'TABLE' });
export const PROCDEF = node('table:primary/s/act_re_procdef', 'Table', 78, 'act_re_procdef', { schema: 's', objectType: 'TABLE' });
export const VIEW = node('table:primary/s/v_tasks', 'Table', 120, 'v_tasks', { schema: 's', objectType: 'VIEW' });
export const COLUMN = node('column:primary/s/act_ru_task/proc_def_id_', 'Column', 1086, 'proc_def_id_', { tableId: 94 });
export const DATASET = node('dataset:12', 'Dataset', 12, 'Tasks', { status: 'PUBLISHED' });
export const DRAFT_DATASET = node('dataset:13', 'Dataset', 13, 'Draft tasks', { status: 'DRAFT' });
export const REPORT = node('report:15', 'Report', 15, 'Open tasks', { published: true });
export const DASHBOARD = node('dashboard:7', 'Dashboard', 7, 'Overview', { published: true });
export const SCHEMA = node('schema:primary/s', 'Schema', null, 's');

export function lineage(patch: Partial<LineageResult> = {}): LineageResult {
  return {
    root: TASK,
    upstream: [PROCDEF],
    downstream: [DATASET, REPORT, DASHBOARD],
    edges: [
      { type: 'USED_BY_DATASET', from: TASK.uid, to: DATASET.uid, properties: {} },
      { type: 'USED_BY_DATASET', from: PROCDEF.uid, to: DATASET.uid, properties: {} },
      { type: 'USED_BY_REPORT', from: DATASET.uid, to: REPORT.uid, properties: {} },
      { type: 'CONTAINS_VISUAL', from: DASHBOARD.uid, to: REPORT.uid, properties: {} },
    ],
    truncated: false,
    source: 'NEO4J',
    ...patch,
  };
}

export function impact(patch: Partial<ImpactResult> = {}): ImpactResult {
  return { root: TASK, views: [VIEW], datasets: [DATASET, DRAFT_DATASET], reports: [REPORT], dashboards: [DASHBOARD], truncated: false, source: 'NEO4J', ...patch };
}

export function hood(patch: Partial<Neighbourhood> = {}): Neighbourhood {
  return {
    root: TASK,
    nodes: [PROCDEF, COLUMN, SCHEMA],
    edges: [
      {
        type: 'REFERENCES',
        from: TASK.uid,
        to: PROCDEF.uid,
        properties: { state: 'PENDING_REVIEW', sourceColumns: ['proc_def_id_'], targetColumns: ['id_'] },
      },
      { type: 'HAS_COLUMN', from: TASK.uid, to: COLUMN.uid, properties: {} },
      { type: 'CONTAINS_TABLE', from: SCHEMA.uid, to: TASK.uid, properties: {} },
    ],
    truncated: false,
    ...patch,
  };
}

export function hop(patch: Partial<JoinHop> = {}): JoinHop {
  return {
    fromTableId: 9,
    fromTable: 's.appdef',
    toTableId: 10,
    toTable: 's.deployment',
    relationshipId: 1,
    relationshipKey: 'rel.1',
    fromColumns: ['deployment_id_'],
    toColumns: ['id_'],
    cardinality: 'MANY_TO_ONE',
    state: 'VERIFIED',
    method: 'DATABASE_CONSTRAINT',
    confidence: 1,
    verified: true,
    ...patch,
  };
}

export function joinResult(patch: Partial<JoinPathResult> = {}): JoinPathResult {
  const hops = [
    hop(),
    hop({ fromTableId: 10, fromTable: 's.deployment', toTableId: 11, toTable: 's.resource', fromColumns: ['id_'], toColumns: ['deployment_id_'], cardinality: 'ONE_TO_MANY', relationshipId: 2 }),
  ];
  return {
    fromTableId: 9,
    toTableId: 11,
    found: true,
    path: { hops, verified: true },
    ambiguous: false,
    alternatives: [],
    includesPending: false,
    source: 'NEO4J',
    ...patch,
  };
}

export function sync(patch: Partial<GraphSync> = {}): GraphSync {
  return {
    id: 4,
    mode: 'FULL',
    partitions: ['catalog-primary'],
    status: 'SUCCEEDED',
    triggeredBy: 'bi.admin',
    startedAt: '2026-12-11T08:49:20Z',
    finishedAt: '2026-12-11T08:49:21Z',
    nodesWritten: 1603,
    edgesWritten: 2051,
    nodesRemoved: 0,
    edgesRemoved: 0,
    error: null,
    ...patch,
  };
}

export function status(patch: Partial<GraphStatus> = {}): GraphStatus {
  return {
    enabled: true,
    available: true,
    error: null,
    scopeSchemas: ['bpa_final_1'],
    lastSync: sync(),
    lastSuccessfulSync: sync(),
    counts: { nodes: { Table: 125, Column: 1471 }, edges: { REFERENCES: 390, HAS_COLUMN: 1471 } },
    recentFailures: [],
    ...patch,
  };
}

export function profileJob(patch: Partial<ProfileJob> = {}): ProfileJob {
  return {
    id: 1,
    connectionKey: 'primary',
    schemaId: null,
    tableId: 21,
    status: 'RUNNING',
    triggeredBy: 'bi.admin',
    totalTables: 1,
    processed: 0,
    failed: 0,
    startedAt: '2026-12-11T08:52:06Z',
    finishedAt: null,
    lastError: null,
    ...patch,
  };
}

export function tableProfile(patch: Partial<TableProfile> = {}): TableProfile {
  return {
    tableId: 21,
    schema: 's',
    table: 'calendar',
    sampleRows: 5,
    sampled: false,
    rowEstimate: null,
    columnsTotal: 3,
    columnsProfiled: 3,
    profiledAt: '2026-12-11T08:52:06Z',
    millis: 18,
    columns: [
      {
        column: 'timezone',
        dataType: 'character varying(64)',
        nullCount: 0,
        nullPct: 0,
        distinctCount: 2,
        distinctEstimate: 2,
        min: null,
        max: null,
        topValues: [
          { value: 'UTC', count: 3 },
          { value: 'Asia/Dhaka', count: 2 },
        ],
        notes: ['NOT_ORDERABLE'],
      },
      { column: 'branch', dataType: 'varchar', nullCount: 5, nullPct: 100, distinctCount: 0, distinctEstimate: 0, min: null, max: null, topValues: null, notes: ['POLICY'] },
      { column: 'updated_at', dataType: 'timestamptz', nullCount: 0, nullPct: 0.4, distinctCount: null, distinctEstimate: 5, min: '2026-10-13', max: '2026-10-14', topValues: [{ value: null, count: 1 }], notes: [] },
    ],
    ...patch,
  };
}

export function failed(patch: Partial<FailedObject> = {}): FailedObject {
  return {
    id: 1,
    connectionId: 1,
    connectionKey: 'primary',
    canonicalId: 'primary/locked/secret_table',
    objectType: 'TABLE',
    schema: 'locked',
    name: 'secret_table',
    stage: 'PRIVILEGES',
    reason: 'permission denied for table secret_table',
    status: 'FAILED',
    attempts: 2,
    lastFailedScanId: 31,
    firstFailedAt: '2026-12-10T08:00:00Z',
    lastFailedAt: '2026-12-11T08:00:00Z',
    resolvedAt: null,
    ...patch,
  };
}

export function unverified(patch: Partial<UnverifiedJoin> = {}): UnverifiedJoin {
  return {
    alias: 'proc',
    parentAlias: 'task',
    parentTableId: 94,
    parentTable: 's.act_ru_task',
    parentColumns: ['proc_def_id_'],
    tableId: 78,
    table: 's.act_re_procdef',
    columns: ['id_'],
    cardinality: 'MANY_TO_ONE',
    relationship: 'MANUAL',
    relationshipId: null,
    relationshipState: null,
    ...patch,
  };
}
