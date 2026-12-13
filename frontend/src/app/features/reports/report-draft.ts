// The report designer's editable state and pure operations on it. The designer keeps one ReportDraft signal;
// every edit goes through a function here and returns a new draft (never mutates).

import {
  Dataset,
  DatasetField,
  MemberRole,
  QueryCalculatedField,
  QueryDefinition,
  QueryFilter,
  QueryHaving,
  QueryResult,
  QuerySort,
  QueryTopN,
  Report,
  ReportRequest,
  Role,
  VisualType,
} from '@core/api/models';
import { hasAnyRole } from '@core/auth/roles';
import { formatCell } from '@shared/charts/value-format';
import {
  VISUAL_OPTIONS_VERSION,
  VisualOptions,
  WELL_SPECS,
  WellId,
  WellItem,
  adaptWells,
  defaultOptions,
  normalizeOptions,
} from '@shared/charts/visual-options';
import { totalsRequest } from '@shared/charts/matrix/matrix-totals';
import { isFilterComplete } from '@shared/query/filter-rules';
import { DesignerField, allowedAggregations, allowedTimeGrains, buildQuery, queryParts, resultColumnName, wellsFromQuery } from '@shared/query/query-builder';
import { activeTopN, completeHaving, dimensionChoices, measureChoices } from './report-analytics';

export interface ReportDraft {
  name: string;
  description: string | null;
  workspaceId: number;
  datasetId: number;
  type: VisualType;
  options: VisualOptions;
  filters: QueryFilter[];
  sort: QuerySort[];
  limit: number | null;
  /** Formulas of this report only (query.calculatedFields). Optional: older drafts have none. */
  calculatedFields?: QueryCalculatedField[];
  /** Conditions on totals (query.having), incomplete ones included. */
  having?: QueryHaving[];
  /** Top / bottom N (query.topN); null = off. */
  topN?: QueryTopN | null;
}

export const DEFAULT_VISUAL: VisualType = 'COLUMN';

export function newDraft(dataset: Pick<Dataset, 'id' | 'workspaceId' | 'name'>): ReportDraft {
  return {
    name: `${dataset.name} report`,
    description: null,
    workspaceId: dataset.workspaceId,
    datasetId: dataset.id,
    type: DEFAULT_VISUAL,
    options: defaultOptions(),
    filters: [],
    sort: [],
    limit: null,
  };
}

/** The draft of a saved report version; wells come from the options, or from the query when there are none. */
export function draftFromReport(report: Pick<Report, 'workspaceId' | 'version'>): ReportDraft {
  const v = report.version;
  const options = normalizeOptions(v.visual.options);
  const hasWells = Object.values(options.wells).some((items) => items.length);
  return {
    name: v.name,
    description: v.description,
    workspaceId: report.workspaceId,
    datasetId: v.datasetId,
    type: v.visual.type,
    options: hasWells ? options : { ...options, wells: wellsFromQuery(v.visual.type, v.query) },
    filters: v.query.filters.map((f) => ({ ...f, values: [...f.values] })),
    sort: v.query.sort.map((s) => ({ ...s })),
    limit: v.query.limit ?? null,
    calculatedFields: (v.query.calculatedFields ?? []).map((c) => ({ ...c })),
    having: (v.query.having ?? []).map((h) => ({ ...h, values: [...(h.values ?? [])] })),
    topN: v.query.topN ? { ...v.query.topN, partitionBy: [...(v.query.topN.partitionBy ?? [])] } : null,
  };
}

export function fieldType(fields: readonly DatasetField[], name: string) {
  return fields.find((f) => f.name === name)?.dataType ?? 'TEXT';
}

/** HAVING / top N choices of the draft (labels do not matter for the query). */
function choices(draft: ReportDraft) {
  const label = () => '';
  return { measures: measureChoices(draft.type, draft.options.wells, label), dimensions: dimensionChoices(draft.type, draft.options.wells, label) };
}

/** The query the draft runs (incomplete filters, totals and top N are left out). */
export function draftQuery(draft: ReportDraft, fields: readonly DatasetField[]): QueryDefinition {
  const c = choices(draft);
  return buildQuery(
    {
      datasetId: draft.datasetId,
      type: draft.type,
      wells: draft.options.wells,
      filters: draft.filters,
      sort: draft.sort,
      limit: draft.limit,
      calculatedFields: draft.calculatedFields ?? [],
      having: completeHaving(draft.having ?? [], c.measures),
      topN: activeTopN(draft.topN, c.measures, c.dimensions),
      totals: totalsRequest(draft.type, draft.options),
    },
    (f) => isFilterComplete(f, fieldType(fields, f.field)),
  );
}

export function toRequest(draft: ReportDraft, fields: readonly DatasetField[], note: string | null): ReportRequest {
  return {
    workspaceId: draft.workspaceId,
    name: draft.name.trim(),
    description: draft.description?.trim() || null,
    datasetId: draft.datasetId,
    visual: { type: draft.type, options: { ...draft.options, v: VISUAL_OPTIONS_VERSION } as unknown as Record<string, unknown> },
    query: draftQuery(draft, fields),
    note: note?.trim() || null,
  };
}

/** A stable string for "has anything changed". */
export function signature(draft: ReportDraft): string {
  return JSON.stringify(draft);
}

function withWells(draft: ReportDraft, wells: VisualOptions['wells']): ReportDraft {
  return pruneSort({ ...draft, options: { ...draft.options, wells } });
}

/** Adds an item to a well at `index` (end by default). A full single-item well has its item replaced. */
export function addToWell(draft: ReportDraft, well: WellId, item: WellItem, index?: number): ReportDraft {
  const spec = WELL_SPECS[draft.type].find((s) => s.id === well);
  if (!spec) return draft;
  let items = [...draft.options.wells[well]];
  if (items.length >= spec.max) {
    if (spec.max !== 1) return draft;
    items = [];
  }
  const at = index === undefined ? items.length : Math.max(0, Math.min(items.length, index));
  items.splice(at, 0, { ...item });
  return withWells(draft, { ...draft.options.wells, [well]: items });
}

export function removeFromWell(draft: ReportDraft, well: WellId, index: number): ReportDraft {
  return withWells(draft, { ...draft.options.wells, [well]: draft.options.wells[well].filter((_, i) => i !== index) });
}

export function moveWithinWell(draft: ReportDraft, well: WellId, from: number, to: number): ReportDraft {
  const items = [...draft.options.wells[well]];
  if (from < 0 || from >= items.length || to < 0 || to >= items.length || from === to) return draft;
  const [moved] = items.splice(from, 1);
  items.splice(to, 0, moved);
  return withWells(draft, { ...draft.options.wells, [well]: items });
}

/** Moves an item to another well, converting it (dimension ↔ measure) with `convert`. */
export function moveBetweenWells(
  draft: ReportDraft,
  from: WellId,
  fromIndex: number,
  to: WellId,
  toIndex: number,
  convert: (item: WellItem) => WellItem,
): ReportDraft {
  const item = draft.options.wells[from][fromIndex];
  if (!item) return draft;
  const removed = removeFromWell(draft, from, fromIndex);
  const added = addToWell(removed, to, convert(item), toIndex);
  return added === removed ? draft : added;
}

export function updateWellItem(draft: ReportDraft, well: WellId, index: number, patch: Partial<WellItem>): ReportDraft {
  const items = draft.options.wells[well].map((item, i) => {
    if (i !== index) return item;
    const next: WellItem = { ...item, ...patch };
    if (!next.modifier) delete next.modifier; // "No calculation": keep the saved options as before
    return next;
  });
  return withWells(draft, { ...draft.options.wells, [well]: items });
}

export function changeType(draft: ReportDraft, type: VisualType): ReportDraft {
  if (type === draft.type) return draft;
  return pruneSort({ ...draft, type, options: { ...draft.options, wells: adaptWells(draft.options.wells, type) } });
}

export interface SortChoice {
  value: string;
  label: string;
}

/** Sortable result columns of the draft (dimensions then measures), with chip labels. */
export function sortChoices(draft: ReportDraft, label: (item: WellItem, kind: 'dimension' | 'measure') => string): SortChoice[] {
  const { dimensions, measures } = queryParts(draft.type, draft.options.wells);
  return [
    ...dimensions.map((d) => {
      const item: WellItem = { field: d.field, timeGrain: d.timeGrain ?? null };
      return { value: resultColumnName(item, 'dimension'), label: label(item, 'dimension') };
    }),
    ...measures.map((m) => {
      const item: WellItem = { field: m.field ?? null, aggregation: m.aggregation ?? null, ...(m.modifier ? { modifier: m.modifier } : {}) };
      return { value: resultColumnName(item, 'measure'), label: label(item, 'measure') };
    }),
  ];
}

/** The measure columns of the draft (result column name and label), e.g. for conditional formatting. */
export function measureColumnChoices(draft: ReportDraft, label: (item: WellItem) => string): SortChoice[] {
  return queryParts(draft.type, draft.options.wells).measures.map((m) => {
    const item: WellItem = { field: m.field ?? null, aggregation: m.aggregation ?? null, ...(m.modifier ? { modifier: m.modifier } : {}) };
    return { value: resultColumnName(item, 'measure'), label: label(item) };
  });
}

/** Drops sorts on columns the query no longer has. */
export function pruneSort(draft: ReportDraft): ReportDraft {
  if (!draft.sort.length) return draft;
  const valid = new Set(sortChoices(draft, () => '').map((c) => c.value));
  const sort = draft.sort.filter((s) => valid.has(s.field));
  return sort.length === draft.sort.length ? draft : { ...draft, sort };
}

/** Well items whose field is gone from the dataset, hidden, or uses an aggregation / grain it no longer allows. */
export function invalidItems(draft: ReportDraft, fields: readonly DesignerField[]): string[] {
  const problems: string[] = [];
  for (const spec of WELL_SPECS[draft.type]) {
    for (const item of draft.options.wells[spec.id]) {
      if (!item.field) continue;
      const field = fields.find((f) => f.name === item.field);
      if (!field || field.access === 'HIDDEN') {
        problems.push(`Field '${item.field}' is not available`);
      } else if (spec.kind === 'dimension' && field.calculated === 'AGGREGATE') {
        problems.push(`${field.label} is an aggregate formula: use it as a value`);
      } else if (spec.kind === 'measure' && item.aggregation && !allowedAggregations(field).includes(item.aggregation)) {
        problems.push(`${field.label} cannot use ${item.aggregation.toLowerCase().replace('_', ' ')}`);
      } else if (spec.kind === 'dimension' && item.timeGrain && !allowedTimeGrains(field).includes(item.timeGrain)) {
        problems.push(`${field.label} cannot be grouped by ${item.timeGrain.toLowerCase()}`);
      }
    }
  }
  return problems;
}

export function canEditReport(myRole: MemberRole | null | undefined, roles: readonly Role[]): boolean {
  return myRole === 'ADMIN' || myRole === 'CONTRIBUTOR' || hasAnyRole(roles, ['PLATFORM_ADMIN']);
}

export function canAdminReport(myRole: MemberRole | null | undefined, roles: readonly Role[]): boolean {
  return myRole === 'ADMIN' || hasAnyRole(roles, ['PLATFORM_ADMIN']);
}

function csvCell(text: string): string {
  // Neutralise spreadsheet formulas and quote when needed (RFC 4180).
  const safe = /^[=+\-@\t\r]/.test(text) && !/^-?\d/.test(text) ? `'${text}` : text;
  return /[",\n\r]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe;
}

/** The result as CSV: header of column labels, raw values (numbers unformatted, dates ISO). */
export function resultToCsv(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions = defaultOptions()): string {
  const header = result.columns.map((c) => csvCell(c.label)).join(',');
  const lines = result.rows.map((row) =>
    result.columns
      .map((c, i) => {
        const v = row[i];
        if (v === null || v === undefined) return '';
        if (typeof v === 'number' || typeof v === 'boolean' || c.dataType === 'DATE' || c.dataType === 'TIMESTAMP') return csvCell(String(v));
        return csvCell(c.masked ? String(v) : formatCell(v, c, options.numberFormat));
      })
      .join(','),
  );
  return [header, ...lines].join('\r\n') + '\r\n';
}

/** A file name from the report name: "Sales by region" → "sales-by-region.csv". */
export function csvFileName(name: string): string {
  const slug = name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
  return `${slug || 'report'}.csv`;
}
