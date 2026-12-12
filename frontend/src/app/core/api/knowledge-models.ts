/** Knowledge preparation (/api/knowledge): readiness, the review inbox, shared column names, AI use and typed joins. */
import { ColumnRole, ValueMeaning } from './models';

/** DRAFTS: Ask may read unreviewed AI text (marked as a draft); APPROVED_ONLY: only reviewed text. */
export type KnowledgeAiUse = 'DRAFTS' | 'APPROVED_ONLY';

/** How prepared one schema is for questions; `score` is 0 to 100. */
export interface Readiness {
  schemaId: number;
  schema: string;
  aiUse: KnowledgeAiUse;
  tables: number;
  profiled: number;
  emptyTables: number;
  described: number;
  reviewed: number;
  columns: number;
  columnsDescribed: number;
  columnsReviewed: number;
  joinsVerified: number;
  joinsPending: number;
  tablesWithRows: number;
  linkedTables: number;
  glossaryMappings: number;
  score: number;
}

export type InboxType = 'DESCRIPTION' | 'JOIN';

/** DESCRIPTION: `id` is the table id. JOIN: `id` is the relationship id. */
export interface InboxItem {
  type: InboxType;
  id: number;
  schema: string;
  title: string;
  detail: string | null;
  confidence: number | null;
  /** Queries in the last 90 days that read the table(s). */
  usage: number;
  pendingColumns: number;
  emptyWhenProfiled: boolean | null;
}

export interface InboxPage {
  items: InboxItem[];
  page: number;
  size: number;
  total: number;
}

export type KnowledgeDecision = 'APPROVE' | 'REJECT';

export interface InboxItemRef {
  type: InboxType;
  id: number;
}

export interface DecideResult {
  done: number;
  failed: { type: InboxType; id: number; error: string }[];
}

export interface NameMeaning {
  description: string | null;
  role: ColumnRole | null;
  columns: number;
}

export interface ColumnName {
  name: string;
  columns: number;
  described: number;
  reviewed: number;
  meanings: NameMeaning[];
}

export interface ColumnNamePage {
  items: ColumnName[];
  page: number;
  size: number;
  total: number;
}

export interface ApplyName {
  schemaId: number;
  name: string;
  description: string;
  role?: ColumnRole | null;
  unit?: string | null;
  values?: ValueMeaning[] | null;
  tableIds?: number[] | null;
  overwriteReviewed?: boolean;
}

export interface TypedJoin {
  schemaId: number | null;
  text: string;
  note?: string | null;
}
