// Turns the designer's wells into the backend QueryDefinition, and maps result columns back to wells.
// Pure functions: the designer, the viewer, dashboards and (next wave) the AI assistant share them.

import {
  DatasetField,
  QueryAggregation,
  QueryDefinition,
  QueryDimension,
  QueryFilter,
  QueryMeasure,
  QueryResult,
  QuerySort,
  ResultColumn,
  TimeGrain,
  VisualType,
} from '@core/api/models';
import { WELL_SPECS, WellId, WellItem, WellKind, Wells, emptyWells } from '../charts/visual-options';

export const DEFAULT_LIMIT = 500;
export const MAX_LIMIT = 10_000;

/** Pseudo field for "count of rows" (a measure without a field). */
export const ROW_COUNT: WellItem = { field: null, aggregation: 'COUNT', timeGrain: null };

export function isDateType(field: Pick<DatasetField, 'dataType'> | null | undefined): boolean {
  return field?.dataType === 'DATE' || field?.dataType === 'TIMESTAMP';
}

/** Aggregations a measure on this field may use (masked fields only count; text and dates have no sums). */
export function allowedAggregations(field: Pick<DatasetField, 'dataType' | 'access'> | null): QueryAggregation[] {
  if (!field) return ['COUNT'];
  if (field.access === 'MASKED') return ['COUNT', 'COUNT_DISTINCT'];
  switch (field.dataType) {
    case 'NUMBER':
      return ['SUM', 'AVG', 'MIN', 'MAX', 'COUNT', 'COUNT_DISTINCT'];
    case 'DATE':
    case 'TIMESTAMP':
      return ['MIN', 'MAX', 'COUNT', 'COUNT_DISTINCT'];
    default:
      return ['COUNT', 'COUNT_DISTINCT'];
  }
}

/** Time grains a dimension on this field may use (dates only, never on masked fields). */
export function allowedTimeGrains(field: Pick<DatasetField, 'dataType' | 'access'> | null): TimeGrain[] {
  return field && isDateType(field) && field.access !== 'MASKED' ? ['DAY', 'WEEK', 'MONTH', 'QUARTER', 'YEAR'] : [];
}

/** The aggregation a field gets when it is dropped on a measure well. */
export function defaultAggregation(field: Pick<DatasetField, 'dataType' | 'access' | 'aggregation'>): QueryAggregation {
  const allowed = allowedAggregations(field);
  const own = field.aggregation;
  if (own !== 'NONE' && allowed.includes(own)) return own;
  return field.dataType === 'NUMBER' && allowed.includes('SUM') ? 'SUM' : field.access === 'MASKED' ? 'COUNT' : 'COUNT_DISTINCT';
}

/** A new well item for a field dropped on a well of the given kind. */
export function wellItemFor(field: DatasetField | null, kind: WellKind, type: VisualType): WellItem {
  if (!field) return { ...ROW_COUNT };
  if (kind === 'measure') {
    return { field: field.name, aggregation: defaultAggregation(field), timeGrain: null };
  }
  const grains = allowedTimeGrains(field);
  const timeGrain: TimeGrain | null = grains.length && type !== 'TABLE' ? 'MONTH' : null;
  return { field: field.name, aggregation: null, timeGrain };
}

/** Where a click on a field (instead of a drag) puts it: dimensions to the first open dimension well, etc. */
export function autoWellFor(field: DatasetField | null, type: VisualType, wells: Wells): WellId | null {
  const kind: WellKind = !field || field.role === 'MEASURE' ? 'measure' : 'dimension';
  const specs = WELL_SPECS[type];
  const open = (id: WellId) => {
    const spec = specs.find((s) => s.id === id);
    return !!spec && wells[id].length < spec.max;
  };
  const preferred = specs.filter((s) => s.kind === kind).map((s) => s.id);
  const fallback = specs.filter((s) => s.kind !== kind).map((s) => s.id);
  return [...preferred, ...fallback].find(open) ?? null;
}

function sameDimension(a: QueryDimension, b: QueryDimension): boolean {
  return a.field === b.field && (a.timeGrain ?? null) === (b.timeGrain ?? null);
}

function sameMeasure(a: QueryMeasure, b: QueryMeasure): boolean {
  return (a.field ?? null) === (b.field ?? null) && (a.aggregation ?? null) === (b.aggregation ?? null);
}

/** Dimensions and measures of the visual, without duplicates, in well order. */
export function queryParts(type: VisualType, wells: Wells): { dimensions: QueryDimension[]; measures: QueryMeasure[] } {
  const ids = new Set(WELL_SPECS[type].map((s) => s.id));
  const dimensions: QueryDimension[] = [];
  const measures: QueryMeasure[] = [];
  for (const id of ['category', 'series'] as const) {
    if (!ids.has(id)) continue;
    for (const item of wells[id]) {
      if (!item.field) continue;
      const dim: QueryDimension = { field: item.field, timeGrain: item.timeGrain ?? null };
      if (!dimensions.some((d) => sameDimension(d, dim))) dimensions.push(dim);
    }
  }
  for (const id of ['values', 'lineValues'] as const) {
    if (!ids.has(id)) continue;
    for (const item of wells[id]) {
      const m: QueryMeasure = { field: item.field ?? null, aggregation: item.aggregation ?? (item.field ? null : 'COUNT') };
      if (!measures.some((x) => sameMeasure(x, m))) measures.push(m);
    }
  }
  return { dimensions, measures };
}

export interface QueryInput {
  datasetId: number;
  type: VisualType;
  wells: Wells;
  filters: QueryFilter[];
  sort: QuerySort[];
  limit: number | null;
}

/** The QueryDefinition for the backend. Filters without the values their operator needs are left out. */
export function buildQuery(input: QueryInput, isComplete: (f: QueryFilter) => boolean = () => true): QueryDefinition {
  const { dimensions, measures } = queryParts(input.type, input.wells);
  const limit = input.limit === null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, Math.round(input.limit)));
  return {
    datasetId: input.datasetId,
    dimensions,
    measures,
    filters: input.filters.filter(isComplete).map((f) => ({ field: f.field, operator: f.operator, values: [...f.values] })),
    sort: input.sort.filter((s) => !!s.field).map((s) => ({ field: s.field, direction: s.direction ?? 'ASC' })),
    limit: input.type === 'KPI' ? 1 : limit,
  };
}

/** Wells for a saved query that has none in its options (first dimension = axis, second = legend). */
export function wellsFromQuery(type: VisualType, query: QueryDefinition): Wells {
  const wells = emptyWells();
  const dims: WellItem[] = query.dimensions.map((d) => ({ field: d.field, aggregation: null, timeGrain: d.timeGrain ?? null }));
  const measures: WellItem[] = query.measures.map((m) => ({ field: m.field ?? null, aggregation: m.aggregation ?? null, timeGrain: null }));
  const hasSeries = WELL_SPECS[type].some((s) => s.id === 'series');
  wells.category = hasSeries ? dims.slice(0, 1) : dims;
  wells.series = hasSeries ? dims.slice(1, 2) : [];
  wells.values = measures;
  return wells;
}

/** Index of the result column for a well item, or -1. */
export function columnIndex(columns: readonly ResultColumn[], item: WellItem, kind: WellKind): number {
  if (kind === 'dimension') {
    return columns.findIndex((c) => c.role === 'DIMENSION' && c.field === item.field && (c.timeGrain ?? null) === (item.timeGrain ?? null));
  }
  const exact = columns.findIndex(
    (c) => c.role === 'MEASURE' && (c.field ?? null) === (item.field ?? null) && (!item.aggregation || c.aggregation === item.aggregation),
  );
  return exact;
}

export interface ResolvedWells {
  category: number[];
  series: number[];
  values: number[];
  lineValues: number[];
}

/**
 * Result column indexes for each well. Without wells (or when none resolve) falls back to the result itself:
 * dimensions on the axis (second one as legend for series charts), measures as values.
 */
export function resolveWells(type: VisualType, wells: Wells | null, result: Pick<QueryResult, 'columns'>): ResolvedWells {
  const columns = result.columns;
  const specs = WELL_SPECS[type];
  const resolved: ResolvedWells = { category: [], series: [], values: [], lineValues: [] };
  if (wells) {
    for (const spec of specs) {
      resolved[spec.id] = wells[spec.id].map((item) => columnIndex(columns, item, spec.kind)).filter((i) => i >= 0);
    }
  }
  const any = resolved.category.length + resolved.series.length + resolved.values.length + resolved.lineValues.length;
  if (any > 0) return resolved;
  const dims = columns.map((c, i) => (c.role === 'DIMENSION' ? i : -1)).filter((i) => i >= 0);
  const measures = columns.map((c, i) => (c.role === 'MEASURE' ? i : -1)).filter((i) => i >= 0);
  const hasSeries = specs.some((s) => s.id === 'series');
  return {
    category: hasSeries ? dims.slice(0, 1) : dims,
    series: hasSeries ? dims.slice(1, 2) : [],
    values: measures,
    lineValues: [],
  };
}

/** Result column name of a well item (for sorting by it): `field`, `field__month`, `field__sum`, `row_count`. */
export function resultColumnName(item: WellItem, kind: WellKind): string {
  if (kind === 'dimension') {
    return item.timeGrain ? `${item.field}__${item.timeGrain.toLowerCase()}` : (item.field ?? '');
  }
  if (!item.field) return 'row_count';
  return item.aggregation ? `${item.field}__${item.aggregation.toLowerCase()}` : item.field;
}

const GRAIN_LABEL: Record<TimeGrain, string> = { DAY: 'Day', WEEK: 'Week', MONTH: 'Month', QUARTER: 'Quarter', YEAR: 'Year' };
const AGG_LABEL: Record<QueryAggregation, string> = {
  SUM: 'Sum',
  AVG: 'Average',
  MIN: 'Min',
  MAX: 'Max',
  COUNT: 'Count',
  COUNT_DISTINCT: 'Distinct count',
};

export function aggregationLabel(agg: QueryAggregation): string {
  return AGG_LABEL[agg];
}

export function timeGrainLabel(grain: TimeGrain): string {
  return GRAIN_LABEL[grain];
}

/** Chip text: "Sum of Amount", "Order date (Month)", "Row count". */
export function wellItemLabel(item: WellItem, kind: WellKind, fieldLabel: (name: string) => string): string {
  if (!item.field) return 'Row count';
  const label = fieldLabel(item.field);
  if (kind === 'dimension') return item.timeGrain ? `${label} (${GRAIN_LABEL[item.timeGrain]})` : label;
  return item.aggregation ? `${AGG_LABEL[item.aggregation]} of ${label}` : label;
}
