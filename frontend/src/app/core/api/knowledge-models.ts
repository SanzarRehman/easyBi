/** Knowledge preparation (/api/knowledge): readiness, the review inbox, shared column names, AI use and typed joins. */
import { ColumnRole, DatasetRequest, FeedbackRating, FeedbackReason, QueryDefinition, ValueMeaning } from './models';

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

export type JoinCheckStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED';

/** A check of a schema's joins against its data: `scored` suggestions given evidence, `added` new suggestions. */
export interface JoinCheck {
  id: number;
  schemaId: number;
  status: JoinCheckStatus;
  scored: number;
  checked: number;
  added: number;
  failed: number;
  lastError: string | null;
  triggeredBy: string;
  startedAt: string;
  finishedAt: string | null;
}

export interface PathOption {
  description: string;
  relationshipIds: number[];
}

/** Where Ask had to ask which way two tables join; `chosen[i]`: how often users picked option i. */
export interface JoinAmbiguity {
  fromTableId: number;
  fromTable: string;
  toTableId: number;
  toTable: string;
  prompt: string;
  options: PathOption[];
  chosen: number[];
  asked: number;
  lastAskedAt: string;
  preferenceId: number | null;
  preferred: number | null;
}

/** The path Ask uses without asking; `verified`: all its joins are still verified. */
export interface JoinPreference {
  id: number;
  tableA: number;
  tableAName: string;
  tableB: number;
  tableBName: string;
  path: PathOption;
  note: string | null;
  verified: boolean;
  createdBy: string;
  createdAt: string;
}

// ---- Documents: specs, change requests and policies read into facts with citations

export type DocumentKind = 'CR' | 'SPEC' | 'POLICY' | 'GLOSSARY' | 'OTHER';
export type FactKind = 'TERM' | 'METRIC' | 'TABLE' | 'COLUMN' | 'JOIN' | 'CHANGE';
export type FactStatus = 'PENDING' | 'APPROVED' | 'REJECTED';
export type ReadStatus = 'NEW' | 'RUNNING' | 'DONE' | 'FAILED';

export interface KnowledgeDocument {
  id: number;
  schemaId: number;
  schema: string;
  title: string;
  kind: DocumentKind;
  fileName: string;
  contentType: 'PDF' | 'DOCX' | 'TEXT';
  sizeBytes: number;
  pages: number | null;
  chars: number;
  chunks: number;
  readStatus: ReadStatus;
  readCalls: number;
  readTokens: number;
  readChunks: number;
  factsFound: number;
  factsDropped: number;
  readError: string | null;
  readBy: string | null;
  readStartedAt: string | null;
  readFinishedAt: string | null;
  uploadedBy: string;
  uploadedAt: string;
  pending: number;
  approved: number;
  rejected: number;
}

/** The fields depend on the kind; see FactModel in the backend. */
export type FactPayload = Record<string, unknown>;

export interface DocumentFact {
  id: number;
  documentId: number;
  kind: FactKind;
  status: FactStatus;
  payload: FactPayload;
  chunk: number;
  page: number | null;
  quote: string;
  tableId: number | null;
  table: string | null;
  columnId: number | null;
  /** The matched table's or column's description now. */
  current: string | null;
  /** Why approving would fail; null when it can be applied. */
  problem: string | null;
  appliedRef: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
  note: string | null;
}

export interface FactPage {
  items: DocumentFact[];
  page: number;
  size: number;
  total: number;
}

export interface FactQuery {
  status?: FactStatus | null;
  kind?: FactKind | null;
  page?: number;
  size?: number;
}

export interface FactsDecided {
  done: number;
  failed: { id: number; error: string }[];
}

export interface DocumentExcerpt {
  chunk: number;
  page: number | null;
  text: string;
}

export interface ImpactNode {
  uid: string;
  kind: string;
  id: number | null;
  name: string;
}

export interface DocumentImpact {
  tables: { id: number | null; name: string; known: boolean; facts: FactKind[] }[];
  datasets: ImpactNode[];
  reports: ImpactNode[];
  dashboards: ImpactNode[];
  terms: { id: number; key: string; name: string; status: string }[];
  truncated: boolean;
}

// ---- Changes found by scans, and preparing a schema

export type ChangeStatus = 'OPEN' | 'HANDLED';

export interface ChangedTableRef {
  id: number;
  name: string;
  columns?: number;
  returned?: boolean;
  addedColumns?: string[];
  removedColumns?: string[];
}

export interface AffectedTermRef {
  id: number;
  name: string;
  status: string;
}

/** What one scan changed in a schema: lists are capped, the counts are not. */
export interface ChangeDetails {
  newTables?: ChangedTableRef[];
  changedTables?: ChangedTableRef[];
  removedTables?: ChangedTableRef[];
  affectedTerms?: AffectedTermRef[];
}

export interface KnowledgeChange {
  id: number;
  schemaId: number;
  schema: string;
  scanJobId: number;
  newTables: number;
  changedTables: number;
  removedTables: number;
  affectedTerms: number;
  details: ChangeDetails | null;
  status: ChangeStatus;
  descriptionJobId: number | null;
  joinCheckId: number | null;
  preparedBy: string | null;
  preparedAt: string | null;
  handledBy: string | null;
  handledAt: string | null;
  detectedAt: string;
}

export interface PrepareRequest {
  describe?: boolean;
  checkJoins?: boolean;
  tokenBudget?: number | null;
}

/** What started; `notes` says what did not and why (the AI is off, a job is running). */
export interface PrepareResult {
  schemaId: number;
  descriptionJobId: number | null;
  joinCheckId: number | null;
  tablesToDescribe: number;
  notes: string[];
}

// ---- Learning from use: ratings of Ask's answers and verified examples

/** The answer of a verified example or a rated answer: a dataset or a proposed one, and the query. */
export interface ExampleAnswer {
  datasetId: number | null;
  datasetName: string | null;
  proposedDataset: DatasetRequest | null;
  query: QueryDefinition;
  title: string | null;
  explanation: string | null;
}

export type FeedbackStatus = 'NEW' | 'REVIEWED';

export interface AnswerFeedback {
  id: number;
  messageId: number | null;
  conversationId: number | null;
  username: string;
  workspaceId: number;
  workspaceName: string;
  rating: FeedbackRating;
  reason: FeedbackReason | null;
  comment: string | null;
  question: string;
  answer: ExampleAnswer;
  status: FeedbackStatus;
  exampleId: number | null;
  reviewNote: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string;
}

export interface FeedbackQuery {
  status?: FeedbackStatus | null;
  rating?: FeedbackRating | null;
  workspaceId?: number | null;
  page?: number;
  size?: number;
}

/** Turns a rated answer into an example; `query` corrects it (needed when the answer was rated wrong). */
export interface PromoteRequest {
  question?: string | null;
  query?: QueryDefinition | null;
  note?: string | null;
}

export type ExampleStatus = 'ACTIVE' | 'RETIRED';
export type ExampleSource = 'FEEDBACK' | 'MANUAL';

export interface AskExample {
  id: number;
  workspaceId: number;
  workspaceName: string;
  question: string;
  answer: ExampleAnswer;
  /** schema.table names the answer reads. */
  tables: string[];
  /** It holds literal values (filters, text in formulas): not shown to users whose rows are filtered. */
  filterValues: boolean;
  note: string | null;
  source: ExampleSource;
  status: ExampleStatus;
  /** Its dataset was deleted. */
  stale: boolean;
  embedded: boolean;
  usedCount: number;
  lastUsedAt: string | null;
  feedbackId: number | null;
  createdBy: string;
  createdAt: string;
  updatedBy: string;
  updatedAt: string;
}

export interface ExampleQuery {
  workspaceId?: number | null;
  status?: ExampleStatus | null;
  q?: string | null;
  page?: number;
  size?: number;
}

export interface ExampleUpdate {
  question?: string | null;
  query?: QueryDefinition | null;
  note?: string | null;
  status?: ExampleStatus | null;
}
