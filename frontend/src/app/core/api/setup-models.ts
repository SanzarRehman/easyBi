import { JoinCheck, KnowledgeAiUse } from './knowledge-models';
import { ScanJob } from './models';

/** The guided setup flow (/api/setup), for PLATFORM_ADMIN, DATA_ADMIN and DATA_STEWARD. */

export type SetupStepId = 'CONNECT' | 'SCAN' | 'DESCRIBE' | 'REVIEW' | 'RELATIONSHIPS' | 'TERMS' | 'READY';
export type SetupStepState = 'DONE' | 'IN_PROGRESS' | 'ATTENTION' | 'NOT_STARTED' | 'UNAVAILABLE';

export interface SetupStep {
  id: SetupStepId;
  state: SetupStepState;
  /** One plain sentence on why the step is in its state. */
  message: string;
  optional: boolean;
}

export interface SetupConnection {
  id: number;
  key: string;
  name: string;
  type: string;
  typeDisplayName: string;
  category: 'DATABASE' | 'FILE' | 'ONLINE' | null;
  /** Data loaded into the managed data store (files, APIs, database copies) instead of queried live. */
  imported: boolean;
  status: 'ACTIVE' | 'DISABLED' | 'ERROR';
  lastTestedAt: string | null;
  lastTestOk: boolean | null;
  /** Only for administrators. */
  lastError: string | null;
  tables: number;
}

export interface SetupSchema {
  id: number;
  name: string;
  tables: number;
  described: number;
  reviewed: number;
  /** Matches the graph scope: joins are discovered and checked. */
  inScope: boolean;
  requiredDone: number;
  requiredTotal: number;
  ready: boolean;
  next: SetupStepId;
}

export interface SetupAi {
  /** The metadata AI channel is on (describing tables). */
  describe: boolean;
  /** The interactive AI channel is on (Ask). */
  ask: boolean;
}

export interface SetupPermissions {
  /** May test, scan and prepare (PLATFORM_ADMIN, DATA_ADMIN). */
  canManage: boolean;
  /** May open Admin → AI settings (PLATFORM_ADMIN). */
  canConfigureAi: boolean;
}

export interface ConnectionSetup {
  connection: SetupConnection;
  lastScan: ScanJob | null;
  schemas: SetupSchema[];
  schemasReady: number;
}

export interface SetupOverview {
  connections: ConnectionSetup[];
  ai: SetupAi;
  permissions: SetupPermissions;
}

export interface SetupDescribeJob {
  id: number;
  status: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | string;
  totalTables: number;
  processed: number;
  described: number;
  failed: number;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
}

export interface SetupDetail {
  aiUse: KnowledgeAiUse;
  score: number;
  tables: number;
  columns: number;
  foreignKeys: number;
  profiled: number;
  described: number;
  reviewed: number;
  tableDrafts: number;
  missing: number;
  columnsDescribed: number;
  columnsReviewed: number;
  columnDrafts: number;
  joinsVerified: number;
  joinsPending: number;
  tablesWithRows: number;
  linkedTables: number;
  ambiguitiesOpen: number;
  ambiguitiesResolved: number;
  preferredPaths: number;
  termsApproved: number;
  termsInReview: number;
  metrics: number;
}

export interface SetupStatus {
  connection: SetupConnection;
  schemas: SetupSchema[];
  /** The schema shown; null when the connection has none yet. */
  schema: SetupSchema | null;
  lastScan: ScanJob | null;
  describeJob: SetupDescribeJob | null;
  otherDescribeJobRunning: boolean;
  joinCheck: JoinCheck | null;
  detail: SetupDetail | null;
  ai: SetupAi;
  permissions: SetupPermissions;
  steps: SetupStep[];
  next: SetupStepId;
  requiredDone: number;
  requiredTotal: number;
  ready: boolean;
}
