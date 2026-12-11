// Test data for the AI admin specs (imported by specs only). Shapes follow backend EmbeddingApi and EvalApi.
import { EmbeddingJob, EmbeddingStatus, EvalMetrics, EvalResult, EvalRun, GoldSetSummary } from '@core/api/ai-admin-models';

export function embeddingJob(patch: Partial<EmbeddingJob> = {}): EmbeddingJob {
  return {
    id: 3,
    status: 'SUCCEEDED',
    model: 'text-embedding-3-small',
    fullRebuild: false,
    triggeredBy: 'bi.admin',
    total: 100,
    processed: 100,
    embedded: 40,
    unchanged: 55,
    removed: 5,
    failed: 0,
    requests: 2,
    dimension: 1536,
    cancelRequested: false,
    startedAt: '2026-12-11T08:00:00Z',
    finishedAt: '2026-12-11T08:01:05Z',
    lastError: null,
    ...patch,
  };
}

/** The dev stack: AI off, so Ask is keyword-only. */
export function keywordOnlyStatus(patch: Partial<EmbeddingStatus> = {}): EmbeddingStatus {
  return {
    available: false,
    retrievalMode: 'KEYWORD_ONLY',
    reason: 'AI_DISABLED',
    message: 'The AI assistant is disabled.',
    provider: null,
    model: null,
    configuredDimensions: null,
    dimension: null,
    pgvector: true,
    indexType: 'hnsw',
    indexPresent: false,
    scopeSchemas: null,
    objects: [
      { type: 'TABLE', total: 4264, embedded: 0 },
      { type: 'COLUMN', total: 51000, embedded: 0 },
    ],
    lastJob: null,
    retrieval: null,
    ...patch,
  };
}

export function hybridStatus(patch: Partial<EmbeddingStatus> = {}): EmbeddingStatus {
  return keywordOnlyStatus({
    available: true,
    retrievalMode: 'HYBRID',
    reason: null,
    message: null,
    provider: 'OPENAI',
    model: 'text-embedding-3-small',
    configuredDimensions: 1024,
    dimension: 1536,
    indexPresent: true,
    scopeSchemas: ['sales', 'hr'],
    objects: [
      { type: 'TABLE', total: 10, embedded: 10 },
      { type: 'GLOSSARY_TERM', total: 4, embedded: 2 },
    ],
    retrieval: { rrfK: 60, keywordWeight: 1, vectorWeight: 1, glossaryWeight: 2, vectorPool: 200, minDatasetSimilarity: 0.3 },
    ...patch,
  });
}

export function goldSet(patch: Partial<GoldSetSummary> = {}): GoldSetSummary {
  return {
    id: 'bpa-core',
    version: 2,
    name: 'BPA core questions',
    description: 'Questions on the workflow engine tables',
    schema: 'bpa_final_1',
    questions: 40,
    difficulties: { EASY: 15, MEDIUM: 20, HARD: 5 },
    categories: { filter: 12, aggregate: 20, topN: 8 },
    ...patch,
  };
}

export function metrics(patch: Partial<EvalMetrics> = {}): EvalMetrics {
  return {
    questions: 10,
    answered: 7,
    clarifications: 1,
    noAnswer: 1,
    errors: 1,
    meanRecallAtK: 0.9,
    meanTableRecall: 0.8,
    meanDefinitionScore: 0.75,
    exactMatchRate: 0.4,
    executed: 7,
    executionSuccessRate: 0.857,
    resultChecks: 5,
    resultMatchRate: 0.6,
    ...patch,
  };
}

export function evalResult(patch: Partial<EvalResult> = {}): EvalResult {
  return {
    ordinal: 1,
    questionId: 'q01',
    question: 'How many open tasks are there per assignee?',
    difficulty: 'EASY',
    categories: ['aggregate'],
    outcome: 'ANSWERED',
    retrievedTables: ['bpa_final_1.act_ru_task', 'bpa_final_1.act_hi_taskinst'],
    recallAtK: 1,
    tableRecall: 1,
    definitionScore: 0.9,
    exactMatch: false,
    executed: true,
    executionOk: true,
    resultMatch: true,
    repairRounds: 0,
    millis: 1200,
    components: {
      dimensions: { expected: 1, drafted: 1, matched: 1, f1: 1 },
      measures: { expected: 1, drafted: 1, matched: 1, f1: 1 },
      filters: { expected: 1, drafted: 2, matched: 1, f1: 0.667 },
    },
    draft: { datasetId: 4, proposedDataset: null, query: { dimensions: ['assignee_'], measures: [{ field: 'id_', agg: 'COUNT' }] }, title: 'Open tasks by assignee', clarification: null },
    error: null,
    ...patch,
  };
}

export function evalRun(patch: Partial<EvalRun> = {}): EvalRun {
  return {
    id: 8,
    goldSetId: 'bpa-core',
    goldSetVersion: 2,
    status: 'SUCCEEDED',
    workspaceId: 1,
    triggeredBy: 'bi.admin',
    provider: 'OPENAI',
    model: 'gpt-5-mini',
    embeddingModel: 'text-embedding-3-small',
    promptVersion: 'ask-v7',
    options: { k: 10, execute: true, limit: null },
    retrievalConfig: { mode: 'HYBRID' },
    total: 3,
    processed: 3,
    metrics: {
      ...metrics(),
      byDifficulty: { HARD: metrics({ questions: 1, meanDefinitionScore: 0.2 }), EASY: metrics({ questions: 2 }) },
      byCategory: { aggregate: metrics({ questions: 2 }), filter: metrics({ questions: 3 }) },
    },
    startedAt: '2026-12-11T08:00:00Z',
    finishedAt: '2026-12-11T08:03:00Z',
    lastError: null,
    results: [
      evalResult(),
      evalResult({
        ordinal: 2,
        questionId: 'q02',
        question: 'Which process has the most incidents?',
        difficulty: 'HARD',
        categories: ['topN'],
        outcome: 'CLARIFICATION',
        definitionScore: 0,
        executed: false,
        executionOk: null,
        resultMatch: null,
        components: null,
        draft: { datasetId: null, proposedDataset: null, query: null, title: null, clarification: { question: 'Incidents of which kind?', options: ['Open', 'All'] } },
      }),
      evalResult({ ordinal: 3, questionId: 'q03', question: 'Average task duration', difficulty: 'MEDIUM', outcome: 'ERROR', definitionScore: null, executed: true, executionOk: false, draft: null, error: 'Provider timed out' }),
    ],
    ...patch,
  };
}
