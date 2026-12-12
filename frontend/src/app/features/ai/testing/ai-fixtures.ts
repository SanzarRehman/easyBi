// Test data for the AI specs (imported by specs only). Shapes follow the backend contract.
import { AskResponse, ConversationDetail, ConversationMessage, DescriptionJob, DescriptionView, ExplainResponse, QueryResult } from '@core/api/models';

export const AI_RESULT: QueryResult = {
  datasetId: 2,
  columns: [
    { name: 'created__month', label: 'Created (Month)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'MONTH' },
    { name: 'row_count', label: 'Row Count', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: null, aggregation: 'COUNT', timeGrain: null },
  ],
  rows: [
    ['2026-01-01', 4],
    ['2026-02-01', 9],
  ],
  rowCount: 2,
  truncated: false,
  warnings: [],
  appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
  sql: null,
  elapsedMillis: 3,
  executedAt: '2026-12-11T00:00:00Z',
};

export function askAnswer(patch: Partial<AskResponse> = {}): AskResponse {
  return {
    datasetId: 2,
    datasetName: 'Tasks',
    proposedDataset: null,
    query: {
      datasetId: 2,
      dimensions: [{ field: 'created', timeGrain: 'MONTH' }],
      measures: [{ field: null, aggregation: 'COUNT' }],
      filters: [],
      sort: [{ field: 'created', direction: 'ASC' }],
      limit: 100,
    },
    visual: { type: 'COLUMN', options: {} },
    title: 'Tasks per month',
    explanation: 'Counts tasks by the month they were created.',
    assumptions: ['“Tasks” means rows of the task table'],
    warnings: ['Months without tasks are not shown'],
    result: AI_RESULT,
    repairRounds: 0,
    ...patch,
  };
}

/** Ask asked back: the tables join in several ways (no query, `explanation` repeats the question). */
export function clarificationAnswer(): AskResponse {
  return askAnswer({
    datasetId: null,
    datasetName: null,
    query: null as unknown as AskResponse['query'],
    visual: null as unknown as AskResponse['visual'],
    title: null,
    explanation: 'Which join should be used?',
    assumptions: null,
    warnings: null,
    result: null,
    clarification: {
      id: 31,
      question: 'Which join should be used?',
      options: ['act_ru_task.proc_def_id_ → act_re_procdef.id_', 'act_ru_task.execution_id_ → act_ru_execution.id_'],
    },
  });
}

export function proposedAnswer(): AskResponse {
  return askAnswer({
    datasetId: null,
    datasetName: null,
    proposedDataset: {
      workspaceId: 5,
      name: 'Tasks and processes',
      description: 'Tasks with their process definition',
      tables: [{ alias: 'task', tableId: 94 }, { alias: 'proc', tableId: 95, parentAlias: 'task', joinType: 'LEFT', cardinality: 'MANY_TO_ONE', joinColumns: [{ parentColumn: 'proc_def_id_', childColumn: 'id_' }] }],
      fields: null,
    },
    query: { dimensions: [{ field: 'proc_name' }], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [], limit: 50 },
    result: null,
    warnings: ['The query was not run because the dataset does not exist yet.'],
  });
}

export const EXPLAINED: ExplainResponse = {
  summary: 'Task creation rose steadily.',
  highlights: ['February had the most tasks (9).'],
  caveats: ['Only two months of data.'],
  rowCount: 2,
  rowsSent: 2,
  dataSent: true,
};

export function descriptionView(patch: Partial<DescriptionView> = {}): DescriptionView {
  return {
    tableId: 94,
    schemaId: 1,
    schema: 'bpa',
    table: 'act_ru_task',
    objectType: 'TABLE',
    comment: null,
    aiDescription: 'Open user tasks of running processes.',
    aiStatus: 'SUGGESTED',
    aiModel: 'test-model',
    generatedAt: '2026-12-10T00:00:00Z',
    reviewedBy: null,
    reviewedAt: null,
    columns: [
      { name: 'id_', dataType: 'varchar', comment: 'Primary key', aiDescription: 'Task id.', aiStatus: 'SUGGESTED' },
      { name: 'name_', dataType: 'varchar', comment: null, aiDescription: 'Task name.', aiStatus: 'SUGGESTED' },
      { name: 'rev_', dataType: 'int4', comment: null, aiDescription: null, aiStatus: 'NONE' },
    ],
    ...patch,
  };
}

export function job(patch: Partial<DescriptionJob> = {}): DescriptionJob {
  return {
    id: 4,
    schemaId: null,
    schema: null,
    onlyWithoutComment: true,
    status: 'RUNNING',
    triggeredBy: 'bi.admin',
    totalTables: 10,
    processed: 3,
    described: 3,
    failed: 0,
    cancelRequested: false,
    startedAt: '2026-12-11T00:00:00Z',
    finishedAt: null,
    lastError: null,
    ...patch,
  };
}

/** One question and its answer (or failure) as stored with a conversation. */
/** A USER message answering clarification 31 with option `option`, then the answer. */
export function choiceExchange(id: number, question: string, option: string): ConversationMessage[] {
  const [user, reply] = exchange(id, question, { withResult: true });
  return [{ ...user, clarificationId: 31, choice: option }, reply];
}

export function exchange(
  id: number,
  question: string,
  reply: { answer?: AskResponse | null; error?: string; withResult?: boolean } = {},
): ConversationMessage[] {
  const answer = reply.error ? null : (reply.answer ?? askAnswer());
  const { result, ...stored } = answer ?? ({} as AskResponse);
  return [
    { id, role: 'USER', question, answer: null, status: 'SUCCESS', error: null, createdAt: '2026-12-10T10:00:00Z' },
    {
      id: id + 1,
      role: 'ASSISTANT',
      question: null,
      answer: answer ? stored : null,
      status: reply.error ? 'FAILED' : 'SUCCESS',
      error: reply.error ?? null,
      createdAt: '2026-12-10T10:00:01Z',
      ...(reply.withResult ? { result: result ?? null } : {}),
    },
  ];
}

export function conversationDetail(id: number, messages: ConversationMessage[] = exchange(1, 'Tasks per month?'), patch: Partial<ConversationDetail> = {}): ConversationDetail {
  return {
    id,
    title: messages.find((m) => m.role === 'USER')?.question ?? 'New conversation',
    titleCustom: false,
    workspaceId: 1,
    workspaceName: 'Sales',
    archived: false,
    favorite: false,
    createdAt: '2026-12-10T10:00:00Z',
    updatedAt: '2026-12-10T10:00:01Z',
    messages,
    ...patch,
  };
}
