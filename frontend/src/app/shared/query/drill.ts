// Drill down and up on a date hierarchy (Power BI style), as pure functions; a dimension that is a level of a dataset
// hierarchy drills along it instead (hierarchy-drill.ts), through the same functions. A report whose query groups a date field
// by a time grain can be re-run one level finer (YEAR → QUARTER → MONTH → DAY; WEEK → DAY) for one clicked period,
// or "expanded" to the next level without picking a period. The backend takes the grain as `drill` and the period as
// two ordinary filters (GTE first day, LT first day after), which is right for dates and timestamps alike.

import { CellValue, QueryDefinition, QueryFilter, ReportDrill, TimeGrain, VisualSpec, VisualType } from '@core/api/models';
import { formatDateValue } from '../charts/value-format';
import { WellItem } from '../charts/visual-options';
import {
  DrillHierarchy,
  HierarchyDrillState,
  hierarchyCanDown,
  hierarchyColumn,
  hierarchyDown,
  hierarchyExpand,
  hierarchyRequest,
  hierarchyTrail,
  hierarchyVisual,
  initialHierarchyDrill,
} from './hierarchy-drill';

/** The next finer level of each grain. Weeks do not nest in months, so a week drills straight to days. */
export const NEXT_GRAIN: Readonly<Record<TimeGrain, TimeGrain | null>> = {
  YEAR: 'QUARTER',
  QUARTER: 'MONTH',
  MONTH: 'DAY',
  WEEK: 'DAY',
  DAY: null,
};

export function nextGrain(grain: TimeGrain): TimeGrain | null {
  return NEXT_GRAIN[grain];
}

/** A period of the hierarchy: `start` inclusive, `end` exclusive (ISO dates). */
export interface Period {
  start: string;
  end: string;
  grain: TimeGrain;
  label: string;
}

/** The ISO date (YYYY-MM-DD) at the start of a result value, or null when the value is not a date. */
export function isoDate(value: CellValue | undefined): string | null {
  if (typeof value !== 'string') return null;
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(value);
  return m ? `${m[1]}-${m[2]}-${m[3]}` : null;
}

/** The ISO date one period of `grain` after `date` (months and quarters keep the day: periods start on day 1). */
export function addPeriod(date: string, grain: TimeGrain): string {
  const [y, m, d] = date.split('-').map(Number);
  const t = new Date(Date.UTC(y, m - 1, d));
  switch (grain) {
    case 'DAY':
      t.setUTCDate(t.getUTCDate() + 1);
      break;
    case 'WEEK':
      t.setUTCDate(t.getUTCDate() + 7);
      break;
    case 'MONTH':
      t.setUTCMonth(t.getUTCMonth() + 1);
      break;
    case 'QUARTER':
      t.setUTCMonth(t.getUTCMonth() + 3);
      break;
    case 'YEAR':
      t.setUTCFullYear(t.getUTCFullYear() + 1);
      break;
  }
  return t.toISOString().slice(0, 10);
}

/** The period a time-grained result value stands for (the value is the period's first day), or null. */
export function periodOf(value: CellValue | undefined, grain: TimeGrain): Period | null {
  const start = isoDate(value);
  if (!start) return null;
  return { start, end: addPeriod(start, grain), grain, label: formatDateValue(start, grain) };
}

/** Filters selecting one or more periods: from the earliest start up to (not including) the latest end. */
export function periodFilters(field: string, periods: readonly Period[]): QueryFilter[] {
  if (!periods.length) return [];
  const start = periods.reduce((a, p) => (p.start < a ? p.start : a), periods[0].start);
  const end = periods.reduce((a, p) => (p.end > a ? p.end : a), periods[0].end);
  return [
    { field, operator: 'GTE', values: [start] },
    { field, operator: 'LT', values: [end] },
  ];
}

export interface DrillLevel {
  grain: TimeGrain;
  /** The period this level is limited to (null at the report's own level, or after "expand" from it). */
  period: Period | null;
}

/** Per visual drill state on a date: `levels[0]` is the report's own grain; the last level is the one shown. */
export interface DateDrillState {
  kind?: undefined;
  field: string;
  /** The result column of the date dimension at the report's own grain (e.g. `order_date__month`). */
  baseColumn: string;
  levels: DrillLevel[];
}

/** A visual's drill state: on a date, or along a dataset hierarchy. */
export type DrillState = DateDrillState | HierarchyDrillState;

/** What a drilled visual sends: the drill (`timeGrain`, or `hierarchy` and `level`) and the filters drilled into. */
export interface DrillRequest extends ReportDrill {
  filters: QueryFilter[];
}

function isHierarchy(state: DrillState): state is HierarchyDrillState {
  return state.kind === 'hierarchy';
}

/** Visuals that can drill: everything with a category axis or rows (not KPI cards or scatter plots). */
const DRILLABLE: readonly VisualType[] = ['TABLE', 'BAR', 'COLUMN', 'LINE', 'AREA', 'PIE', 'DONUT', 'STACKED_BAR', 'COMBO'];

/**
 * The drill state at the report's own level, or null when the visual cannot drill: the first dimension (in query
 * order) that is a date with a grain to refine, or a level (not the last) of one of the dataset's `hierarchies`.
 */
export function initialDrill(type: VisualType, query: QueryDefinition | null | undefined): DateDrillState | null;
export function initialDrill(type: VisualType, query: QueryDefinition | null | undefined, hierarchies: readonly DrillHierarchy[]): DrillState | null;
export function initialDrill(type: VisualType, query: QueryDefinition | null | undefined, hierarchies: readonly DrillHierarchy[] = []): DrillState | null {
  if (!query || !DRILLABLE.includes(type)) return null;
  const formulas = new Set((query.calculatedFields ?? []).map((c) => c.name));
  for (const dim of query.dimensions) {
    if (formulas.has(dim.field)) continue;
    if (dim.timeGrain) {
      if (nextGrain(dim.timeGrain) !== null) {
        return { field: dim.field, baseColumn: `${dim.field}__${dim.timeGrain.toLowerCase()}`, levels: [{ grain: dim.timeGrain, period: null }] };
      }
    } else if (hierarchies.length) {
      const h = initialHierarchyDrill(query, dim.field, hierarchies);
      if (h) return h;
    }
  }
  return null;
}

export function currentLevel(state: DateDrillState): DrillLevel {
  return state.levels[state.levels.length - 1];
}

/** The result column of the drilled dimension at the level shown. */
export function currentColumn(state: DrillState): string {
  return isHierarchy(state) ? hierarchyColumn(state) : `${state.field}__${currentLevel(state).grain.toLowerCase()}`;
}

export function canDrillDown(state: DrillState | null): boolean {
  if (!state) return false;
  return isHierarchy(state) ? hierarchyCanDown(state) : nextGrain(currentLevel(state).grain) !== null;
}

export function canDrillUp(state: DrillState | null): boolean {
  return !!state && state.levels.length > 1;
}

/** One level finer, limited to the period (or value) clicked; null when there is no finer level or no value. */
export function drillDown(state: DrillState, value: CellValue | undefined): DrillState | null {
  if (isHierarchy(state)) return hierarchyDown(state, value);
  const level = currentLevel(state);
  const next = nextGrain(level.grain);
  const period = periodOf(value, level.grain);
  if (!next || !period) return null;
  return { ...state, levels: [...state.levels, { grain: next, period }] };
}

/** One level finer for every period shown (keeps the current period limit, if any). */
export function expandLevel(state: DrillState): DrillState | null {
  if (isHierarchy(state)) return hierarchyExpand(state);
  const level = currentLevel(state);
  const next = nextGrain(level.grain);
  if (!next) return null;
  return { ...state, levels: [...state.levels, { grain: next, period: level.period }] };
}

/** Back one level; at the report's own level nothing changes. */
export function drillUp<S extends DrillState>(state: S): S {
  return state.levels.length > 1 ? ({ ...state, levels: state.levels.slice(0, -1) } as S) : state;
}

export function isDrilled(state: DrillState | null): boolean {
  return canDrillUp(state);
}

/** What to send for the level shown: null at the report's own level. */
export function drillRequest(state: DrillState | null): DrillRequest | null {
  if (!state || !isDrilled(state)) return null;
  if (isHierarchy(state)) return hierarchyRequest(state);
  const level = currentLevel(state);
  return { field: state.field, timeGrain: level.grain, filters: level.period ? periodFilters(state.field, [level.period]) : [] };
}

/** The run API's `drill` for a drill request (without its filters, which go with the run's filters). */
export function reportDrill(r: DrillRequest | null): ReportDrill | null {
  if (!r) return null;
  return r.hierarchy ? { field: r.field, hierarchy: r.hierarchy, level: r.level ?? null } : { field: r.field, timeGrain: r.timeGrain ?? null };
}

/** "2024 › Q1 2024 · Month" style trail of the level shown, for a breadcrumb under the title. */
export function drillTrail(state: DrillState | null): string {
  if (!state || !isDrilled(state)) return '';
  if (isHierarchy(state)) return hierarchyTrail(state);
  const level = currentLevel(state);
  const periods = state.levels.map((l) => l.period).filter((p): p is Period => !!p);
  const seen = new Set<string>();
  const labels = periods.map((p) => p.label).filter((l) => !seen.has(l) && !!seen.add(l));
  return [...labels, `by ${level.grain.toLowerCase()}`].join(' › ');
}

/**
 * The visual with its wells following the drill (the date item's grain set to the level shown), so the chart finds
 * the drilled result column (`order_date__day` instead of `order_date__month`).
 */
export function drilledVisual(visual: VisualSpec, state: DrillState | null): VisualSpec {
  if (!state || !isDrilled(state)) return visual;
  if (isHierarchy(state)) return hierarchyVisual(visual, state);
  const wells = visual.options?.['wells'];
  if (!wells || typeof wells !== 'object') return visual;
  const base = state.levels[0].grain;
  const grain = currentLevel(state).grain;
  const patch = (items: unknown) =>
    Array.isArray(items)
      ? items.map((item: Partial<WellItem> | null) => (item && item.field === state.field && item.timeGrain === base ? { ...item, timeGrain: grain } : item))
      : items;
  const w = wells as Record<string, unknown>;
  return { ...visual, options: { ...visual.options, wells: { ...w, category: patch(w['category']), series: patch(w['series']) } } };
}

/** Whether the drill is along a dataset hierarchy (icons and labels differ from a date drill). */
export function isHierarchyDrill(state: DrillState | null): state is HierarchyDrillState {
  return !!state && isHierarchy(state);
}

/**
 * The value of a clicked point at the level shown that can be drilled into, or null: none at the finest level, for a
 * missing or empty value, or for a masked value (it would not match the real one).
 */
export function drillPointValue(
  state: DrillState | null,
  point: { values: readonly { column: { name: string; masked?: boolean }; value: CellValue }[] },
): CellValue {
  if (!state || !canDrillDown(state)) return null;
  const column = currentColumn(state);
  const v = point.values.find((x) => x.column.name === column);
  if (!v || v.value === null || v.value === undefined || v.column.masked) return null;
  return v.value;
}
