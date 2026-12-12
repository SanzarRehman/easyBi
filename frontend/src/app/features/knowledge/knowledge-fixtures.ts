import { InboxItem, Readiness } from '@core/api/knowledge-models';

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
