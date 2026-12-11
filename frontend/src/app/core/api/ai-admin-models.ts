// AI administration (wave 7b): embeddings for hybrid retrieval and the Ask accuracy eval harness.
// Mirrors com.easybi.ai.embedding.EmbeddingApi and com.easybi.ai.eval.EvalApi. Dates are ISO-8601 strings.

export type RetrievalMode = 'HYBRID' | 'KEYWORD_ONLY';
export type EmbeddingReason = 'AI_DISABLED' | 'NO_EMBEDDING_MODEL' | 'PROVIDER_UNSUPPORTED' | 'PGVECTOR_MISSING' | 'NOT_EMBEDDED' | 'REINDEX_REQUIRED';
export type EmbeddedObjectType = 'TABLE' | 'COLUMN' | 'GLOSSARY_TERM' | 'DATASET' | 'DATASET_FIELD';
export type AiJobStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';

export interface EmbeddingObjectCount {
  type: EmbeddedObjectType;
  total: number;
  embedded: number;
}

export interface RetrievalSettings {
  rrfK: number;
  keywordWeight: number;
  vectorWeight: number;
  glossaryWeight: number;
  vectorPool: number;
  minDatasetSimilarity: number;
}

export interface EmbeddingJob {
  id: number;
  status: AiJobStatus;
  model: string | null;
  fullRebuild: boolean;
  triggeredBy: string | null;
  total: number;
  processed: number;
  embedded: number;
  unchanged: number;
  removed: number;
  failed: number;
  requests: number;
  dimension: number | null;
  cancelRequested: boolean;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
}

/** GET /api/ai/embeddings/status. */
export interface EmbeddingStatus {
  available: boolean;
  retrievalMode: RetrievalMode;
  reason: EmbeddingReason | null;
  message: string | null;
  provider: string | null;
  model: string | null;
  configuredDimensions: number | null;
  dimension: number | null;
  pgvector: boolean;
  indexType: string | null;
  indexPresent: boolean;
  scopeSchemas: string[] | null;
  objects: EmbeddingObjectCount[];
  lastJob: EmbeddingJob | null;
  retrieval: RetrievalSettings | null;
}

// ---- Eval ----------------------------------------------------------------------------------------------------------

export type EvalDifficulty = 'EASY' | 'MEDIUM' | 'HARD' | string;
export type EvalOutcome = 'ANSWERED' | 'CLARIFICATION' | 'NO_ANSWER' | 'ERROR';
export type EvalComponentName = 'dimensions' | 'measures' | 'filters' | 'having' | 'topN' | 'calculated';
export const EVAL_COMPONENTS: readonly EvalComponentName[] = ['dimensions', 'measures', 'filters', 'having', 'topN', 'calculated'];

/** GET /api/ai/eval/gold-sets: a gold set without its questions' answers. */
export interface GoldSetSummary {
  id: string;
  version: number;
  name: string;
  description: string | null;
  schema: string | null;
  questions: number;
  difficulties: Record<string, number>;
  categories: Record<string, number>;
}

export interface EvalMetrics {
  questions: number;
  answered: number;
  clarifications: number;
  noAnswer: number;
  errors: number;
  meanRecallAtK: number | null;
  meanTableRecall: number | null;
  meanDefinitionScore: number | null;
  exactMatchRate: number | null;
  executed: number;
  executionSuccessRate: number | null;
  resultChecks: number;
  resultMatchRate: number | null;
}

export interface EvalRunMetrics extends EvalMetrics {
  byDifficulty?: Record<string, EvalMetrics> | null;
  byCategory?: Record<string, EvalMetrics> | null;
}

export interface EvalComponentScore {
  expected: number;
  drafted: number;
  matched: number;
  f1: number | null;
}

export interface EvalDraft {
  datasetId: number | null;
  proposedDataset: unknown;
  query: unknown;
  title: string | null;
  clarification?: AskClarification | null;
}

export interface EvalResult {
  ordinal: number;
  questionId: string;
  question: string;
  difficulty: EvalDifficulty;
  categories: string[];
  outcome: EvalOutcome;
  retrievedTables: string[] | null;
  recallAtK: number | null;
  tableRecall: number | null;
  definitionScore: number | null;
  exactMatch: boolean | null;
  executed: boolean | null;
  executionOk: boolean | null;
  resultMatch: boolean | null;
  repairRounds: number | null;
  millis: number | null;
  components: Partial<Record<EvalComponentName, EvalComponentScore>> | null;
  draft: EvalDraft | null;
  error: string | null;
}

export interface EvalRun {
  id: number;
  goldSetId: string;
  goldSetVersion: number;
  status: AiJobStatus;
  workspaceId: number | null;
  triggeredBy: string | null;
  provider: string | null;
  model: string | null;
  embeddingModel: string | null;
  promptVersion: string | null;
  options: { k?: number; execute?: boolean; limit?: number | null; strictSchema?: boolean; [key: string]: unknown } | null;
  retrievalConfig: ({ mode?: RetrievalMode } & Partial<RetrievalSettings> & Record<string, unknown>) | null;
  total: number;
  processed: number;
  metrics: EvalRunMetrics | null;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
  /** Only on GET /runs/{id}. */
  results?: EvalResult[] | null;
}

export interface EvalRunRequest {
  goldSetId: string;
  workspaceId: number;
  questionIds?: string[] | null;
  limit?: number | null;
  k?: number | null;
  execute?: boolean;
  strictSchema?: boolean;
}

/** An Ask answer that needs a choice first (wave 6b/7b). */
export interface AskClarification {
  /** The stored clarification a choice refers to (POST /api/ai/ask or the conversation's messages). */
  id?: number | null;
  question: string;
  options: string[];
}
