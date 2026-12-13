// Turns the designer's wells into the backend QueryDefinition, and maps result columns back to wells.
// Pure functions: the designer, the viewer, dashboards and (next wave) the AI assistant share them.

import {
  CalculationKind,
  DatasetField,
  QueryAggregation,
  QueryCalculatedField,
  QueryDefinition,
  QueryDimension,
  QueryFilter,
  QueryHaving,
  QueryMeasure,
  QueryResult,
  QuerySort,
  QueryTopN,
  QueryTotals,
  ResultColumn,
  TimeGrain,
  VisualType,
} from '@core/api/models';
import { WELL_SPECS, WellId, WellItem, WellKind, Wells, emptyWells } from '../charts/visual-options';
import { cleanModifier, modifierLabel, modifierSuffix, normalizeModifier, sameModifierColumn } from './modifiers';

/**
 * A field as the designer uses it: a dataset field, or a formula shown like one. `calculated` is the formula's
 * kind (an AGGREGATE formula is a measure that is never aggregated again); `adHoc` marks formulas of this report.
 */
export type DesignerField = DatasetField & { calculated?: CalculationKind | null; adHoc?: boolean };

type AggregationInput = Pick<DatasetField, 'dataType' | 'access'> & { calculated?: CalculationKind | null };

export const DEFAULT_LIMIT = 500;
export const MAX_LIMIT = 10_000;

/** Pseudo field for "count of rows" (a measure without a field). */
export const ROW_COUNT: WellItem = { field: null, aggregation: 'COUNT', timeGrain: null };

export function isDateType(field: Pick<DatasetField, 'dataType'> | null | undefined): boolean {
  return field?.dataType === 'DATE' || field?.dataType === 'TIMESTAMP';
}

/** Aggregations a measure on this field may use (masked fields only count; text and dates have no sums). */
export function allowedAggregations(field: AggregationInput | null): QueryAggregation[] {
  if (!field) return ['COUNT'];
  if (field.calculated === 'AGGREGATE') return [];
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
export function allowedTimeGrains(field: AggregationInput | null): TimeGrain[] {
  return field && isDateType(field) && field.access !== 'MASKED' ? ['DAY', 'WEEK', 'MONTH', 'QUARTER', 'YEAR'] : [];
}

/** The aggregation a field gets when it is dropped on a measure well (null for an aggregate formula). */
export function defaultAggregation(field: AggregationInput & Pick<DatasetField, 'aggregation'>): QueryAggregation | null {
  const allowed = allowedAggregations(field);
  if (!allowed.length) return null;
  const own = field.aggregation;
  if (own !== 'NONE' && allowed.includes(own)) return own;
  return field.dataType === 'NUMBER' && allowed.includes('SUM') ? 'SUM' : field.access === 'MASKED' ? 'COUNT' : 'COUNT_DISTINCT';
}

/** A new well item for a field dropped on a well of the given kind. */
export function wellItemFor(field: DesignerField | null, kind: WellKind, type: VisualType): WellItem {
  if (!field) return { ...ROW_COUNT };
  if (kind === 'measure') {
    return { field: field.name, aggregation: defaultAggregation(field), timeGrain: null };
  }
  const grains = allowedTimeGrains(field);
  const timeGrain: TimeGrain | null = grains.length && type !== 'TABLE' ? 'MONTH' : null;
  return { field: field.name, aggregation: null, timeGrain };
}

/** Where a click on a field (instead of a drag) puts it: dimensions to the first open dimension well, etc. */
export function autoWellFor(field: DesignerField | null, type: VisualType, wells: Wells): WellId | null {
  const kind: WellKind = !field || field.role === 'MEASURE' ? 'measure' : 'dimension';
  const specs = WELL_SPECS[type];
  const onlyMeasure = !field || field.calculated === 'AGGREGATE';
  const open = (id: WellId) => {
    const spec = specs.find((s) => s.id === id);
    return !!spec && wells[id].length < spec.max;
  };
  const preferred = specs.filter((s) => s.kind === kind).map((s) => s.id);
  const fallback = onlyMeasure ? [] : specs.filter((s) => s.kind !== kind).map((s) => s.id);
  return [...preferred, ...fallback].find(open) ?? null;
}

function sameDimension(a: QueryDimension, b: QueryDimension): boolean {
  return a.field === b.field && (a.timeGrain ?? null) === (b.timeGrain ?? null);
}

function sameMeasure(a: QueryMeasure, b: QueryMeasure): boolean {
  return (a.field ?? null) === (b.field ?? null) && (a.aggregation ?? null) === (b.aggregation ?? null) && sameModifierColumn(a.modifier, b.modifier);
}

/** The query measure of a well item (a modifier only when there is one, so older queries keep their shape). */
export function measureOf(item: WellItem): QueryMeasure {
  const m: QueryMeasure = { field: item.field ?? null, aggregation: item.aggregation ?? (item.field ? null : 'COUNT') };
  if (item.modifier) m.modifier = cleanModifier(item.modifier);
  return m;
}

/** Where each query measure comes from: `[i]` = the well and index of the item behind `measures[i]`. */
export function measureSources(type: VisualType, wells: Wells): { well: WellId; index: number }[] {
  const ids = new Set(WELL_SPECS[type].map((s) => s.id));
  const seen: QueryMeasure[] = [];
  const sources: { well: WellId; index: number }[] = [];
  for (const id of ['values', 'lineValues'] as const) {
    if (!ids.has(id)) continue;
    wells[id].forEach((item, index) => {
      const m = measureOf(item);
      if (seen.some((x) => sameMeasure(x, m))) return;
      seen.push(m);
      sources.push({ well: id, index });
    });
  }
  return sources;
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
      const m = measureOf(item);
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
  /** Ad hoc formulas of the report (sent only when there are some). */
  calculatedFields?: readonly QueryCalculatedField[];
  /** Conditions on totals; the caller leaves out incomplete ones (sent only when there are some). */
  having?: readonly QueryHaving[];
  topN?: QueryTopN | null;
  /** Subtotals and grand totals (MATRIX, TABLE with a total row); sent only when given. */
  totals?: QueryTotals | null;
}

/**
 * The QueryDefinition for the backend. Filters without the values their operator needs are left out. The wave-7
 * parts (formulas, HAVING, top N) are only added when used, so older reports produce the same JSON as before.
 */
export function buildQuery(input: QueryInput, isComplete: (f: QueryFilter) => boolean = () => true): QueryDefinition {
  const { dimensions, measures } = queryParts(input.type, input.wells);
  const limit = input.limit === null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, Math.round(input.limit)));
  const query: QueryDefinition = {
    datasetId: input.datasetId,
    dimensions,
    measures,
    filters: input.filters.filter(isComplete).map((f) => ({ field: f.field, operator: f.operator, values: [...f.values] })),
    sort: input.sort.filter((s) => !!s.field).map((s) => ({ field: s.field, direction: s.direction ?? 'ASC' })),
    limit: input.type === 'KPI' ? 1 : limit,
  };
  if (input.calculatedFields?.length) {
    query.calculatedFields = input.calculatedFields.map((c) => ({ name: c.name, expression: c.expression, label: c.label ?? null, format: c.format ?? null }));
  }
  if (input.having?.length) {
    query.having = input.having.map((h) => ({ ...h, values: [...h.values] }));
  }
  if (input.topN) {
    query.topN = { ...input.topN, partitionBy: [...(input.topN.partitionBy ?? [])] };
  }
  if (input.totals) {
    query.totals = { groupings: input.totals.groupings.map((g) => [...g]) };
  }
  return query;
}

/** Wells for a saved query that has none in its options (first dimension = axis, second = legend). */
export function wellsFromQuery(type: VisualType, query: QueryDefinition): Wells {
  const wells = emptyWells();
  const dims: WellItem[] = query.dimensions.map((d) => ({ field: d.field, aggregation: null, timeGrain: d.timeGrain ?? null }));
  const measures: WellItem[] = query.measures.map((m) => {
    const modifier = normalizeModifier(m.modifier);
    return { field: m.field ?? null, aggregation: m.aggregation ?? null, timeGrain: null, ...(modifier ? { modifier } : {}) };
  });
  const hasSeries = WELL_SPECS[type].some((s) => s.id === 'series');
  if (type === 'MATRIX') {
    // Every dimension but the last are rows, the last (of two or more) the columns: the server's default totals.
    const rows = dims.length >= 2 ? dims.length - 1 : dims.length;
    wells.category = dims.slice(0, rows);
    wells.series = dims.slice(rows);
  } else {
    wells.category = hasSeries ? dims.slice(0, 1) : dims;
    wells.series = hasSeries ? dims.slice(1, 2) : [];
  }
  wells.values = measures;
  return wells;
}

/** Index of the result column for a well item, or -1. */
export function columnIndex(columns: readonly ResultColumn[], item: WellItem, kind: WellKind): number {
  if (kind === 'dimension') {
    return columns.findIndex((c) => c.role === 'DIMENSION' && c.field === item.field && (c.timeGrain ?? null) === (item.timeGrain ?? null));
  }
  return columns.findIndex(
    (c) =>
      c.role === 'MEASURE' &&
      (c.field ?? null) === (item.field ?? null) &&
      (!item.aggregation || c.aggregation === item.aggregation) &&
      (c.modifier ?? null) === (item.modifier?.type ?? null),
  );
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
  const base = !item.field ? 'row_count' : item.aggregation ? `${item.field}__${item.aggregation.toLowerCase()}` : item.field;
  return item.modifier ? base + modifierSuffix(item.modifier.type) : base;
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

/** Chip text: "Sum of Amount", "Order date (Month)", "Row count". The modifier has its own badge. */
export function wellItemLabel(item: WellItem, kind: WellKind, fieldLabel: (name: string) => string): string {
  if (!item.field) return 'Row count';
  const label = fieldLabel(item.field);
  if (kind === 'dimension') return item.timeGrain ? `${label} (${GRAIN_LABEL[item.timeGrain]})` : label;
  return item.aggregation ? `${AGG_LABEL[item.aggregation]} of ${label}` : label;
}

/** Text for a measure including its modifier: "Sum of Amount (running total)" (sort and Totals choices). */
export function measureLabel(item: WellItem, fieldLabel: (name: string) => string): string {
  const base = wellItemLabel(item, 'measure', fieldLabel);
  if (!item.modifier) return base;
  const text = modifierLabel(item.modifier, fieldLabel);
  return `${base} (${text.charAt(0).toLowerCase()}${text.slice(1)})`;
}
