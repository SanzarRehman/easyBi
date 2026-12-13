import { SetupOverview, SetupSchema, SetupStatus, SetupStep, SetupStepId, SetupStepState } from '@core/api/setup-models';

/** Test data for the setup flow. */

export const STEP_IDS: readonly SetupStepId[] = ['CONNECT', 'SCAN', 'DESCRIBE', 'REVIEW', 'RELATIONSHIPS', 'TERMS', 'READY'];

export function schema(overrides: Partial<SetupSchema> = {}): SetupSchema {
  return { id: 9, name: 'sales', tables: 12, described: 4, reviewed: 2, inScope: true, requiredDone: 2, requiredTotal: 5, ready: false, next: 'DESCRIBE', ...overrides };
}

/** Steps in flow order; `states` overrides some (the rest are DONE). */
export function steps(states: Partial<Record<SetupStepId, SetupStepState>> = {}): SetupStep[] {
  return STEP_IDS.map((id) => ({ id, state: states[id] ?? 'DONE', message: `${id} message`, optional: id === 'TERMS' }));
}

export function status(overrides: Partial<SetupStatus> = {}): SetupStatus {
  const s = schema();
  return {
    connection: {
      id: 4,
      key: 'sales_db',
      name: 'Sales DB',
      type: 'POSTGRESQL',
      typeDisplayName: 'PostgreSQL',
      category: 'DATABASE',
      imported: false,
      status: 'ACTIVE',
      lastTestedAt: '2026-12-01T10:00:00Z',
      lastTestOk: true,
      lastError: null,
      tables: 40,
    },
    schemas: [s, schema({ id: 10, name: 'archive', inScope: false, requiredTotal: 4, ready: true, next: 'READY' })],
    schema: s,
    lastScan: {
      id: 31,
      type: 'INCREMENTAL',
      status: 'SUCCEEDED',
      triggeredBy: 'bi.admin',
      startedAt: '2026-12-01T10:00:00Z',
      finishedAt: '2026-12-01T10:01:00Z',
      sourceVersion: null,
      schemas: 2,
      tables: 40,
      columns: 300,
      added: 0,
      changed: 0,
      removed: 0,
      unchanged: 40,
      error: null,
    },
    describeJob: null,
    otherDescribeJobRunning: false,
    joinCheck: null,
    detail: {
      aiUse: 'DRAFTS',
      score: 41,
      tables: 12,
      columns: 90,
      foreignKeys: 7,
      profiled: 5,
      described: 4,
      reviewed: 2,
      tableDrafts: 2,
      missing: 8,
      columnsDescribed: 30,
      columnsReviewed: 10,
      columnDrafts: 20,
      joinsVerified: 7,
      joinsPending: 3,
      tablesWithRows: 10,
      linkedTables: 8,
      ambiguitiesOpen: 1,
      ambiguitiesResolved: 0,
      preferredPaths: 0,
      termsApproved: 0,
      termsInReview: 0,
      metrics: 0,
    },
    ai: { describe: true, ask: true },
    permissions: { canManage: true, canConfigureAi: true },
    steps: steps({ DESCRIBE: 'ATTENTION', REVIEW: 'ATTENTION', RELATIONSHIPS: 'ATTENTION', TERMS: 'NOT_STARTED', READY: 'NOT_STARTED' }),
    next: 'DESCRIBE',
    requiredDone: 2,
    requiredTotal: 5,
    ready: false,
    ...overrides,
  };
}

export function overview(overrides: Partial<SetupOverview> = {}): SetupOverview {
  const s = status();
  return {
    connections: [
      { connection: s.connection, lastScan: s.lastScan, schemas: s.schemas, schemasReady: 1 },
      {
        connection: { ...s.connection, id: 5, key: 'files', name: 'Budget files', type: 'CSV', typeDisplayName: 'CSV file', category: 'FILE', imported: true, tables: 0, lastTestOk: null },
        lastScan: null,
        schemas: [],
        schemasReady: 0,
      },
    ],
    ai: { describe: true, ask: true },
    permissions: { canManage: true, canConfigureAi: true },
    ...overrides,
  };
}
