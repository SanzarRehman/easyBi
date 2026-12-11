// Turns an AI "Ask" answer into the frontend's own shapes: a visual for the preview, a report draft for the
// designer, a ReportRequest for "Save as report". Pure functions. The model's `visual.options` is not trusted to
// be in our v1 shape: wells are always derived from the answer's query and the visual type, and when the query
// does not fit that visual the answer falls back to a table (which shows every dimension and measure).

import {
  AskQuery,
  AskResponse,
  QueryDefinition,
  QueryFilter,
  QuerySort,
  ReportRequest,
  VISUAL_TYPES,
  VisualSpec,
  VisualType,
} from '@core/api/models';
import { VISUAL_OPTIONS_VERSION, VisualOptions, WELL_SPECS, Wells, missingWells, normalizeOptions } from '../charts/visual-options';
import { buildQuery, queryParts, resultColumnName, wellsFromQuery } from '../query/query-builder';

/** Same shape as the report designer's ReportDraft (features/reports/report-draft.ts). */
export interface AiReportDraft {
  name: string;
  description: string | null;
  workspaceId: number;
  datasetId: number;
  type: VisualType;
  options: VisualOptions;
  filters: QueryFilter[];
  sort: QuerySort[];
  limit: number | null;
}

export const AI_REPORT_NOTE = 'Created from an AI answer';

/** A known visual type, else TABLE. */
export function askVisualType(raw: unknown): VisualType {
  const upper = typeof raw === 'string' ? raw.trim().toUpperCase() : '';
  return (VISUAL_TYPES as readonly string[]).includes(upper) ? (upper as VisualType) : 'TABLE';
}

function asQuery(query: AskQuery | null | undefined, datasetId: number): QueryDefinition {
  return {
    datasetId,
    dimensions: (query?.dimensions ?? []).map((d) => ({ field: d.field, timeGrain: d.timeGrain ?? null })),
    measures: (query?.measures ?? []).map((m) => ({ field: m.field ?? null, aggregation: m.aggregation ?? (m.field ? null : 'COUNT') })),
    filters: (query?.filters ?? []).map((f) => ({ field: f.field, operator: f.operator, values: [...(f.values ?? [])] })),
    sort: (query?.sort ?? []).map((s) => ({ field: s.field, direction: s.direction ?? 'ASC' })),
    limit: query?.limit ?? null,
  };
}

/** True when the wells hold every dimension and measure of the query, within each well's limits. */
function fits(type: VisualType, wells: Wells, query: QueryDefinition): boolean {
  const parts = queryParts(type, wells);
  const dims = new Set(query.dimensions.map((d) => `${d.field}|${d.timeGrain ?? ''}`)).size;
  const measures = new Set(query.measures.map((m) => `${m.field ?? ''}|${m.aggregation ?? ''}`)).size;
  const withinMax = WELL_SPECS[type].every((spec) => wells[spec.id].length <= spec.max);
  return withinMax && parts.dimensions.length === dims && parts.measures.length === measures && missingWells(type, wells) === null;
}

/** The visual type and wells for an answer's query: the suggested type when the query fits it, else TABLE. */
export function askWells(rawType: unknown, query: AskQuery | null | undefined): { type: VisualType; wells: Wells } {
  const q = asQuery(query, 0);
  const type = askVisualType(rawType);
  const wells = wellsFromQuery(type, q);
  if (fits(type, wells, q)) return { type, wells };
  return { type: 'TABLE', wells: wellsFromQuery('TABLE', q) };
}

/** The answer's visual, ready for eb-chart and for saving (v1 options; title = the report name). */
export function askVisual(answer: Pick<AskResponse, 'visual' | 'query'>): VisualSpec {
  const { type, wells } = askWells(answer.visual?.type, answer.query);
  const options: VisualOptions = { ...normalizeOptions(answer.visual?.options), wells, title: { show: true, text: null } };
  return { type, options: options as unknown as Record<string, unknown> };
}

/** Sorts on result column names (`field`, `field__month`, `field__sum`, `row_count`); unknown fields are dropped. */
export function askSort(query: AskQuery | null | undefined): QuerySort[] {
  const q = asQuery(query, 0);
  const byField = new Map<string, string>();
  const names = new Set<string>();
  for (const d of q.dimensions) {
    const name = resultColumnName({ field: d.field, timeGrain: d.timeGrain ?? null }, 'dimension');
    names.add(name);
    if (!byField.has(d.field)) byField.set(d.field, name);
  }
  for (const m of q.measures) {
    const name = resultColumnName({ field: m.field ?? null, aggregation: m.aggregation ?? null }, 'measure');
    names.add(name);
    const key = m.field ?? 'row_count';
    if (!byField.has(key)) byField.set(key, name);
  }
  const sort: QuerySort[] = [];
  for (const s of q.sort) {
    const field = names.has(s.field) ? s.field : byField.get(s.field);
    if (field && !sort.some((x) => x.field === field)) sort.push({ field, direction: s.direction ?? 'ASC' });
  }
  return sort;
}

/** The report designer's draft for an answer on an existing (or just created) dataset. */
export function askToDraft(answer: AskResponse, datasetId: number, workspaceId: number): AiReportDraft {
  const visual = askVisual(answer);
  const q = asQuery(answer.query, datasetId);
  const name = (answer.title ?? '').trim().slice(0, 200) || 'AI report';
  return {
    name,
    description: null,
    workspaceId,
    datasetId,
    type: visual.type,
    options: visual.options as unknown as VisualOptions,
    filters: q.filters,
    sort: askSort(answer.query),
    limit: q.limit ?? null,
  };
}

/** The query a draft runs and saves (the designer builds the same one from the wells). */
export function draftQueryOf(draft: AiReportDraft): QueryDefinition {
  return buildQuery({ datasetId: draft.datasetId, type: draft.type, wells: draft.options.wells, filters: draft.filters, sort: draft.sort, limit: draft.limit });
}

/** POST /api/reports body for "Save as report". */
export function draftToRequest(draft: AiReportDraft, name: string, note: string | null = AI_REPORT_NOTE): ReportRequest {
  return {
    workspaceId: draft.workspaceId,
    name: name.trim(),
    description: draft.description,
    datasetId: draft.datasetId,
    visual: { type: draft.type, options: { ...draft.options, v: VISUAL_OPTIONS_VERSION } as unknown as Record<string, unknown> },
    query: draftQueryOf(draft),
    note,
  };
}

/** The answer after its proposed dataset was saved: the query now points at the new dataset. */
export function withCreatedDataset(answer: AskResponse, datasetId: number, datasetName: string): AskResponse {
  return {
    ...answer,
    datasetId,
    datasetName,
    proposedDataset: null,
    query: { ...answer.query, datasetId },
    warnings: (answer.warnings ?? []).filter((w) => !/not (been )?run|was not run|isn't run|is not run/i.test(w)),
  };
}
