import { AnswerFeedback, AskExample, DocumentFact, ExampleAnswer, KnowledgeChange, KnowledgeDocument, InboxItem, Readiness } from '@core/api/knowledge-models';
import { QueryDefinition } from '@core/api/models';

export function readiness(overrides: Partial<Readiness> = {}): Readiness {
  return {
    schemaId: 1,
    schema: 'bpa',
    aiUse: 'DRAFTS',
    tables: 10,
    profiled: 8,
    emptyTables: 2,
    described: 6,
    reviewed: 2,
    columns: 100,
    columnsDescribed: 60,
    columnsReviewed: 10,
    joinsVerified: 4,
    joinsPending: 3,
    tablesWithRows: 8,
    linkedTables: 5,
    glossaryMappings: 1,
    score: 42,
    ...overrides,
  };
}

export function inboxItem(overrides: Partial<InboxItem> = {}): InboxItem {
  return {
    type: 'DESCRIPTION',
    id: 7,
    schema: 'bpa',
    title: 'act_ru_task',
    detail: 'Open user tasks.',
    confidence: null,
    usage: 3,
    pendingColumns: 4,
    emptyWhenProfiled: false,
    ...overrides,
  };
}

export function knowledgeDocument(overrides: Partial<KnowledgeDocument> = {}): KnowledgeDocument {
  return {
    id: 4,
    schemaId: 3,
    schema: 'sales',
    title: 'CR 42',
    kind: 'CR',
    fileName: 'cr-42.pdf',
    contentType: 'PDF',
    sizeBytes: 20480,
    pages: 3,
    chars: 4000,
    chunks: 2,
    readStatus: 'DONE',
    readCalls: 1,
    readTokens: 1500,
    readChunks: 2,
    factsFound: 2,
    factsDropped: 0,
    readError: null,
    readBy: 'bi.admin',
    readStartedAt: '2026-12-12T09:00:00Z',
    readFinishedAt: '2026-12-12T09:01:00Z',
    uploadedBy: 'sam',
    uploadedAt: '2026-12-12T08:00:00Z',
    pending: 2,
    approved: 0,
    rejected: 0,
    ...overrides,
  };
}

export function documentFact(overrides: Partial<DocumentFact> = {}): DocumentFact {
  return {
    id: 10,
    documentId: 4,
    kind: 'TERM',
    status: 'PENDING',
    payload: { name: 'Invoice', definition: 'A bill sent to a customer.', synonyms: ['Bill'] },
    chunk: 0,
    page: 2,
    quote: 'An invoice is a bill',
    tableId: null,
    table: null,
    columnId: null,
    current: null,
    problem: null,
    appliedRef: null,
    decidedBy: null,
    decidedAt: null,
    note: null,
    ...overrides,
  };
}

export function knowledgeChange(overrides: Partial<KnowledgeChange> = {}): KnowledgeChange {
  return {
    id: 1,
    schemaId: 3,
    schema: 'sales',
    scanJobId: 12,
    newTables: 1,
    changedTables: 1,
    removedTables: 1,
    affectedTerms: 1,
    details: {
      newTables: [{ id: 21, name: 'refund', columns: 3 }],
      changedTables: [{ id: 22, name: 'account', addedColumns: ['region'], removedColumns: ['old_code'] }],
      removedTables: [{ id: 23, name: 'old_bill' }],
      affectedTerms: [{ id: 5, name: 'Old billing', status: 'APPROVED' }],
    },
    status: 'OPEN',
    descriptionJobId: null,
    joinCheckId: null,
    preparedBy: null,
    preparedAt: null,
    handledBy: null,
    handledAt: null,
    detectedAt: '2026-12-12T09:00:00Z',
    ...overrides,
  };
}

export function exampleAnswer(overrides: Partial<ExampleAnswer> = {}): ExampleAnswer {
  return {
    datasetId: 4,
    datasetName: 'Orders',
    proposedDataset: null,
    query: { datasetId: 4, dimensions: [{ field: 'status' }], measures: [{ field: 'total_amount', aggregation: 'SUM' }], filters: [], sort: [] } as unknown as QueryDefinition,
    title: 'Revenue by status',
    explanation: null,
    ...overrides,
  };
}

export function answerFeedback(overrides: Partial<AnswerFeedback> = {}): AnswerFeedback {
  return {
    id: 1,
    messageId: 2,
    conversationId: 3,
    username: 'north.analyst',
    workspaceId: 1,
    workspaceName: 'Sales',
    rating: 'DOWN',
    reason: 'WRONG_FILTER',
    comment: 'We meant 2023',
    question: 'Revenue by status in 2024',
    answer: exampleAnswer(),
    status: 'NEW',
    exampleId: null,
    reviewNote: null,
    reviewedBy: null,
    reviewedAt: null,
    createdAt: '2026-12-12T09:00:00Z',
    ...overrides,
  };
}

export function askExample(overrides: Partial<AskExample> = {}): AskExample {
  return {
    id: 7,
    workspaceId: 1,
    workspaceName: 'Sales',
    question: 'Revenue by status in 2023',
    answer: exampleAnswer(),
    tables: ['sales.sales_order', 'sales.customer'],
    filterValues: true,
    note: 'The year was wrong',
    source: 'FEEDBACK',
    status: 'ACTIVE',
    stale: false,
    embedded: false,
    usedCount: 2,
    lastUsedAt: '2026-12-12T10:00:00Z',
    feedbackId: 1,
    createdBy: 'bi.admin',
    createdAt: '2026-12-12T09:30:00Z',
    updatedBy: 'bi.admin',
    updatedAt: '2026-12-12T09:30:00Z',
    ...overrides,
  };
}
