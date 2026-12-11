// Totals (HAVING), top N and the mapping of query errors to designer controls. Pure functions over the
// designer's draft; report-draft.ts puts them into the QueryDefinition.

import { ApiFieldError, FieldDataType, HavingOperator, QueryAggregation, QueryCalculatedField, QueryFilter, QueryHaving, QuerySort, QueryTopN, VisualType } from '@core/api/models';
import { WELL_SPECS, WellId, WellItem, Wells } from '@shared/charts/visual-options';
import { isFilterComplete } from '@shared/query/filter-rules';
import { measureSources, queryParts, resultColumnName } from '@shared/query/query-builder';

/** Value of the "Row count" choice in Totals and Top N: field null + COUNT counts rows. */
export const ROWS_CHOICE = '__rows__';
export const MAX_TOP_N = 1000;
export const MAX_HAVING = 20;

export interface MeasureChoice {
  /** Result column name, or ROWS_CHOICE. */
  value: string;
  label: string;
}

export interface DimensionChoice {
  /** Result column name (`created__month`). */
  value: string;
  label: string;
}

/** The measures a HAVING condition or top N can use: the query's measure columns, then "Row count". */
export function measureChoices(type: VisualType, wells: Wells, label: (item: WellItem) => string): MeasureChoice[] {
  const { measures } = queryParts(type, wells);
  const choices = measures.map((m) => {
    const item: WellItem = { field: m.field ?? null, aggregation: m.aggregation ?? null, modifier: m.modifier ?? null };
    return { value: resultColumnName(item, 'measure'), label: label(item) };
  });
  // Row count is always the ROWS_CHOICE (field null + COUNT), whether or not it is one of the visual's values, so a
  // condition on it survives adding or removing Row count from the wells.
  const rows = choices.findIndex((c) => c.value === 'row_count');
  return rows >= 0 ? choices.map((c, i) => (i === rows ? { ...c, value: ROWS_CHOICE } : c)) : [...choices, { value: ROWS_CHOICE, label: 'Row count' }];
}

export function dimensionChoices(type: VisualType, wells: Wells, label: (item: WellItem) => string): DimensionChoice[] {
  return queryParts(type, wells).dimensions.map((d) => {
    const item: WellItem = { field: d.field, timeGrain: d.timeGrain ?? null };
    return { value: resultColumnName(item, 'dimension'), label: label(item) };
  });
}

/** The choice value of a stored HAVING / top N target. */
export function targetValue(t: { field: string | null; aggregation?: QueryAggregation | null }): string {
  return t.field === null ? ROWS_CHOICE : t.field;
}

/** The stored target of a choice value. */
export function targetOf(value: string): { field: string | null; aggregation: QueryAggregation | null } {
  return value === ROWS_CHOICE ? { field: null, aggregation: 'COUNT' } : { field: value, aggregation: null };
}

export const HAVING_OPERATORS: readonly { value: HavingOperator; label: string; values: 0 | 1 | 2 }[] = [
  { value: 'GT', label: 'greater than', values: 1 },
  { value: 'GTE', label: 'at least', values: 1 },
  { value: 'LT', label: 'less than', values: 1 },
  { value: 'LTE', label: 'at most', values: 1 },
  { value: 'EQ', label: 'equals', values: 1 },
  { value: 'NEQ', label: 'is not', values: 1 },
  { value: 'BETWEEN', label: 'between', values: 2 },
  { value: 'IS_NULL', label: 'is empty', values: 0 },
  { value: 'IS_NOT_NULL', label: 'is not empty', values: 0 },
];

export function havingValueCount(op: HavingOperator): number {
  return HAVING_OPERATORS.find((o) => o.value === op)?.values ?? 1;
}

/** Why a HAVING condition is left out of the query, or null when it is complete and on a measure of the query. */
export function havingProblem(h: QueryHaving, choices: readonly MeasureChoice[]): string | null {
  if (!choices.some((c) => c.value === targetValue(h))) return 'Pick a value of the visual';
  const needed = havingValueCount(h.operator);
  if (h.values.length < needed || h.values.slice(0, needed).some((v) => v === '' || !Number.isFinite(Number(v)))) {
    return needed === 2 ? 'Enter two numbers' : 'Enter a number';
  }
  return null;
}

/** HAVING conditions ready for the query (numbers as numbers). */
export function completeHaving(having: readonly QueryHaving[], choices: readonly MeasureChoice[]): QueryHaving[] {
  return having
    .filter((h) => havingProblem(h, choices) === null)
    .map((h) => ({ ...h, aggregation: h.aggregation ?? null, values: h.values.slice(0, havingValueCount(h.operator)).map(Number) }));
}

/** Why "Others" cannot be used (the server needs exactly one dimension and no per-group ranking), or null. */
export function othersUnavailable(dimensions: number, partitioned: boolean): string | null {
  if (partitioned) return 'Others is not available when ranking within a group.';
  if (dimensions !== 1) return dimensions === 0 ? 'Others needs a field on the axis.' : 'Others needs exactly one field on the axis and legend together.';
  return null;
}

/** Why the top N is left out of the query, or null. */
export function topNProblem(t: QueryTopN, measures: readonly MeasureChoice[], dimensions: readonly DimensionChoice[]): string | null {
  if (!dimensions.length) return 'Top N needs a field on the axis';
  if (!measures.some((c) => c.value === targetValue(t))) return 'Pick the value to rank by';
  if (!Number.isInteger(t.n) || t.n < 1 || t.n > MAX_TOP_N) return `N must be a whole number from 1 to ${MAX_TOP_N}`;
  const within = (t.partitionBy ?? []).filter((p) => dimensions.some((d) => d.value === p));
  if (within.length >= dimensions.length) return 'Ranking within a group needs another field to rank';
  return null;
}

/** The top N for the query: unknown groups dropped, Others only where the server allows it. */
export function activeTopN(t: QueryTopN | null | undefined, measures: readonly MeasureChoice[], dimensions: readonly DimensionChoice[]): QueryTopN | null {
  if (!t || topNProblem(t, measures, dimensions)) return null;
  const partitionBy = (t.partitionBy ?? []).filter((p) => dimensions.some((d) => d.value === p));
  const others = !!t.others && othersUnavailable(dimensions.length, partitionBy.length > 0) === null;
  return { field: t.field, aggregation: t.aggregation ?? null, n: t.n, direction: t.direction ?? 'TOP', partitionBy, others };
}

// ---- Errors → controls ---------------------------------------------------------------------------------------

/** Query errors placed next to the control they are about; `general` holds the rest. */
export interface PlacedErrors {
  /** By well and item index (a measure's modifier or aggregation, a dimension's grain). */
  wells: Partial<Record<WellId, Record<number, string>>>;
  having: Record<number, string>;
  topN: string | null;
  /** Report formulas by name. */
  formulas: Record<string, ApiFieldError[]>;
  filters: Record<number, string>;
  sort: Record<number, string>;
  general: ApiFieldError[];
}

export function noErrors(): PlacedErrors {
  return { wells: {}, having: {}, topN: null, formulas: {}, filters: {}, sort: {}, general: [] };
}

export interface ErrorContext {
  type: VisualType;
  wells: Wells;
  filters: readonly QueryFilter[];
  sort: readonly QuerySort[];
  having: readonly QueryHaving[];
  formulas: readonly QueryCalculatedField[];
  measureChoices: readonly MeasureChoice[];
  fieldType: (name: string) => FieldDataType;
}

function dimensionSources(type: VisualType, wells: Wells): { well: WellId; index: number }[] {
  const ids = new Set(WELL_SPECS[type].map((s) => s.id));
  const seen = new Set<string>();
  const out: { well: WellId; index: number }[] = [];
  for (const id of ['category', 'series'] as const) {
    if (!ids.has(id)) continue;
    wells[id].forEach((item, index) => {
      if (!item.field) return;
      const key = `${item.field}|${item.timeGrain ?? ''}`;
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ well: id, index });
    });
  }
  return out;
}

/** Positions in the draft of the items the query kept (incomplete ones are left out of the query). */
function keptIndexes<T>(items: readonly T[], keep: (item: T) => boolean): number[] {
  return items.map((item, i) => (keep(item) ? i : -1)).filter((i) => i >= 0);
}

const PATH = /^(dimensions|measures|having|filters|sort|calculatedFields)\[(\d+)\]/;

/** Places each error by its `path` (`measures[0].modifier`, `having[1]`, `topN`, `calculatedFields[2].expression`). */
export function placeErrors(errors: readonly ApiFieldError[], ctx: ErrorContext): PlacedErrors {
  const placed = noErrors();
  const measures = measureSources(ctx.type, ctx.wells);
  const dimensions = dimensionSources(ctx.type, ctx.wells);
  const having = keptIndexes(ctx.having, (h) => havingProblem(h, ctx.measureChoices) === null);
  const filters = keptIndexes(ctx.filters, (f) => isFilterComplete(f, ctx.fieldType(f.field)));
  const sort = keptIndexes(ctx.sort, (s) => !!s.field);
  const formulaNames = new Set(ctx.formulas.map((f) => f.name));
  const toWell = (src: { well: WellId; index: number } | undefined, message: string): boolean => {
    if (!src) return false;
    const well = (placed.wells[src.well] ??= {});
    well[src.index] ??= message;
    return true;
  };
  for (const e of errors) {
    const path = e.path ?? '';
    if (path === 'topN' || path.startsWith('topN.')) {
      placed.topN ??= e.message;
      continue;
    }
    const m = PATH.exec(path);
    let done = false;
    if (m) {
      const i = Number(m[2]);
      switch (m[1]) {
        case 'measures':
          done = toWell(measures[i], e.message);
          break;
        case 'dimensions':
          done = toWell(dimensions[i], e.message);
          break;
        case 'having':
          if (having[i] !== undefined) {
            placed.having[having[i]] ??= e.message;
            done = true;
          }
          break;
        case 'filters':
          if (filters[i] !== undefined) {
            placed.filters[filters[i]] ??= e.message;
            done = true;
          }
          break;
        case 'sort':
          if (sort[i] !== undefined) {
            placed.sort[sort[i]] ??= e.message;
            done = true;
          }
          break;
        case 'calculatedFields': {
          const name = ctx.formulas[i]?.name;
          if (name) {
            (placed.formulas[name] ??= []).push(e);
            done = true;
          }
          break;
        }
      }
    }
    // A problem inside a report formula used somewhere else is shown on the formula too.
    if (e.field && formulaNames.has(e.field) && !(m && m[1] === 'calculatedFields')) {
      (placed.formulas[e.field] ??= []).push({ ...e });
    }
    if (!done) placed.general.push(e);
  }
  return placed;
}

/** True when some error is shown next to a control (so the canvas only needs a pointer to it). */
export function hasPlacedErrors(p: PlacedErrors): boolean {
  return (
    Object.values(p.wells).some((w) => w && Object.keys(w).length > 0) ||
    Object.keys(p.having).length > 0 ||
    p.topN !== null ||
    Object.keys(p.formulas).length > 0 ||
    Object.keys(p.filters).length > 0 ||
    Object.keys(p.sort).length > 0
  );
}
