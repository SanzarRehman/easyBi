// Drill-through (Power BI style), as pure functions: which target reports a clicked point can open, the filters the
// target opens with (the clicked values of its drill-through fields, plus the source's active filters when the
// target keeps them), and how those filters travel in the target's URL (`?filters=`, JSON). The URL is not trusted:
// parseUrlFilters keeps only well-formed filters, and the server checks every filter like any other.

import { DrillThroughTarget, FilterOperator, FilterValue, QueryFilter } from '@core/api/models';
import { PointMenuItem } from '../charts/chart.component';
import { ChartPoint, PointValue, pointFilters } from '../charts/chart-points';

/** Menu item ids for drill-through choices: `drillthrough:<reportId>`. */
export const DRILL_THROUGH_PREFIX = 'drillthrough:';
/** Query parameter marking an arrival by drill-through (the viewer offers "Back"). */
export const DRILL_THROUGH_PARAM = 'from';
export const DRILL_THROUGH_VALUE = 'drillthrough';

const MAX_URL_FILTERS = 50;
const MAX_URL_VALUES = 500;
const OPERATORS: ReadonlySet<FilterOperator> = new Set<FilterOperator>([
  'EQ',
  'NEQ',
  'GT',
  'GTE',
  'LT',
  'LTE',
  'IN',
  'NOT_IN',
  'BETWEEN',
  'CONTAINS',
  'STARTS_WITH',
  'IS_NULL',
  'IS_NOT_NULL',
  'RELATIVE_DATE',
]);

/** The point's values a target can filter on: of its drill-through fields, and not masked (a mask never matches). */
function targetValues(target: DrillThroughTarget, point: ChartPoint): PointValue[] {
  const fields = new Set(target.fields);
  return point.values.filter((v) => !!v.column.field && fields.has(v.column.field) && !v.column.masked);
}

/** The targets the point can drill through to: those with at least one of their fields among its values. */
export function targetsFor(targets: readonly DrillThroughTarget[], point: ChartPoint): DrillThroughTarget[] {
  return targets.filter((t) => targetValues(t, point).length > 0);
}

/** "Drill through → <report>" menu items for the point. */
export function drillThroughItems(targets: readonly DrillThroughTarget[], point: ChartPoint): PointMenuItem[] {
  return targetsFor(targets, point).map((t) => ({ id: `${DRILL_THROUGH_PREFIX}${t.reportId}`, label: `Drill through → ${t.name}`, icon: 'external' }));
}

/** The target a menu choice stands for, or null when the choice is not a drill-through. */
export function targetOfChoice(targets: readonly DrillThroughTarget[], action: string): DrillThroughTarget | null {
  if (!action.startsWith(DRILL_THROUGH_PREFIX)) return null;
  const id = Number(action.slice(DRILL_THROUGH_PREFIX.length));
  return targets.find((t) => t.reportId === id) ?? null;
}

/**
 * The filters the target opens with: the clicked values of its drill-through fields and, when it keeps all filters,
 * the source's active filters on other fields (the clicked value wins on the same field).
 */
export function drillThroughFilters(target: DrillThroughTarget, point: ChartPoint, sourceFilters: readonly QueryFilter[]): QueryFilter[] {
  const clicked = pointFilters(targetValues(target, point));
  if (!target.keepAllFilters) return clicked;
  const taken = new Set(clicked.map((f) => f.field));
  return [...clicked, ...sourceFilters.filter((f) => !taken.has(f.field))];
}

export function encodeUrlFilters(filters: readonly QueryFilter[]): string {
  return JSON.stringify(filters.map((f) => ({ field: f.field, operator: f.operator, values: f.values })));
}

function isValue(v: unknown): v is FilterValue {
  return typeof v === 'string' || typeof v === 'boolean' || (typeof v === 'number' && Number.isFinite(v));
}

/** The well-formed filters of a `?filters=` value (anything else is dropped); empty for a missing or broken value. */
export function parseUrlFilters(text: string | null | undefined): QueryFilter[] {
  if (!text) return [];
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return [];
  }
  if (!Array.isArray(parsed)) return [];
  const filters: QueryFilter[] = [];
  for (const item of parsed.slice(0, MAX_URL_FILTERS)) {
    if (!item || typeof item !== 'object') continue;
    const { field, operator, values } = item as Record<string, unknown>;
    if (typeof field !== 'string' || !field || field.length > 200) continue;
    if (typeof operator !== 'string' || !OPERATORS.has(operator as FilterOperator)) continue;
    if (!Array.isArray(values) || values.length > MAX_URL_VALUES || !values.every(isValue)) continue;
    filters.push({ field, operator: operator as FilterOperator, values: [...values] });
  }
  return filters;
}
