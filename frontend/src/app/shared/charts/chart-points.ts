// Data points of a rendered visual, as pure functions: which dimension values an ECharts click (series index, data
// index) or a table cell stands for, how a point becomes query filters, and how a chart option is dimmed around the
// selected points. Used for cross-filtering, drill-down and "Show details".

import type { EChartsOption } from 'echarts';
import { CellValue, QueryDefinition, QueryFilter, QueryResult, ResultColumn } from '@core/api/models';
import { resolveWells } from '../query/query-builder';
import { periodFilters, periodOf, Period } from '../query/drill';
import { ChartInput, HTML_VISUALS, categoryLabel, pieSlices, pivot, scatterGroups } from './chart-options';
import { funnelPointValues } from './types/funnel';
import { heatmapPointValues } from './types/heatmap';
import { mapPointValues } from './types/map';
import { treemapPointValues } from './types/treemap';
import { waterfallPointValues } from './types/waterfall';

/** One dimension value of a point, with the result column it came from. */
export interface PointValue {
  column: ResultColumn;
  value: CellValue;
}

/** A data point: the dimension values it stands for (category, legend value, detail) and a readable label. */
export interface ChartPoint {
  values: PointValue[];
  label: string;
}

/** A point by result column name → raw value, for matching and highlighting. */
export type PointKey = Record<string, CellValue>;

/** How much non-selected marks are faded. */
export const DIMMED_OPACITY = 0.25;

/** The label of a set of point values: "TX · Toys". */
export function pointLabel(values: readonly PointValue[]): string {
  return values.map((v) => categoryLabel(v.value, v.column)).join(' · ');
}

function point(values: PointValue[]): ChartPoint | null {
  return values.length ? { values, label: pointLabel(values) } : null;
}

/** Point values of the newer visuals, by series and data index (TREEMAP and MAP: by the data item's `pointIndex`). */
const TYPE_POINTS: Partial<Record<ChartInput['type'], (input: ChartInput, wells: ReturnType<typeof resolveWells>) => (PointValue[] | null)[][]>> = {
  FUNNEL: funnelPointValues,
  TREEMAP: treemapPointValues,
  WATERFALL: waterfallPointValues,
  HEATMAP: heatmapPointValues,
  MAP: mapPointValues,
};

/**
 * Every point of a chart, by `[seriesIndex][dataIndex]` as ECharts numbers them (or by a data item's `pointIndex`,
 * see `markIndex`); null where a mark stands for no single value (the folded "Other" series or slice, a waterfall's
 * total). TABLE, KPI, MATRIX and GAUGE have none (table cells are points; a gauge has no dimension).
 */
export function chartPoints(input: ChartInput): (ChartPoint | null)[][] {
  const { type, result } = input;
  if (HTML_VISUALS.includes(type) || type === 'GAUGE') return [];
  const wells = resolveWells(type, input.options.wells, result);
  const byType = TYPE_POINTS[type];
  if (byType) return byType(input, wells).map((series) => series.map((values) => (values ? point(values) : null)));
  const cols = result.columns;
  if (type === 'PIE' || type === 'DONUT') {
    const catCol = wells.category[0] !== undefined ? cols[wells.category[0]] : null;
    return [pieSlices(result, wells).map((s) => (catCol && s.raw !== undefined ? point([{ column: catCol, value: s.raw }]) : null))];
  }
  if (type === 'SCATTER') {
    const di = wells.category[0] ?? -1;
    const si = wells.series[0] ?? -1;
    return scatterGroups(result, wells).map((g) =>
      g.rows.map((r) => {
        const values: PointValue[] = [];
        if (di >= 0) values.push({ column: cols[di], value: result.rows[r][di] });
        if (si >= 0) values.push({ column: cols[si], value: result.rows[r][si] });
        return point(values);
      }),
    );
  }
  const p = pivot(result, wells);
  const seriesCol = wells.series[0] !== undefined && wells.values.length ? cols[wells.series[0]] : null;
  return p.series.map((s) =>
    p.categories.map((category) => {
      if (seriesCol && s.raw === undefined) return null; // the folded "Other" series
      const values: PointValue[] = [];
      if (p.categoryColumn) values.push({ column: p.categoryColumn, value: category });
      if (seriesCol) values.push({ column: seriesCol, value: s.raw ?? null });
      return point(values);
    }),
  );
}

/** The point of one table row: all its dimension values. */
export function rowPoint(result: Pick<QueryResult, 'columns' | 'rows'>, row: number): ChartPoint | null {
  const cells = result.rows[row];
  if (!cells) return null;
  return point(result.columns.map((column, i) => ({ column, value: cells[i] })).filter((v) => v.column.role === 'DIMENSION'));
}

/** The point of one table cell: its value when the column is a dimension, else null. */
export function cellPoint(result: Pick<QueryResult, 'columns' | 'rows'>, row: number, col: number): ChartPoint | null {
  const column = result.columns[col];
  const cells = result.rows[row];
  if (!column || !cells || column.role !== 'DIMENSION') return null;
  return point([{ column, value: cells[col] }]);
}

export function pointKey(p: ChartPoint): PointKey {
  const key: PointKey = {};
  for (const v of p.values) key[v.column.name] = v.value;
  return key;
}

function same(a: CellValue | undefined, b: CellValue | undefined): boolean {
  if (a === null || a === undefined || b === null || b === undefined) return (a ?? null) === (b ?? null);
  return String(a) === String(b);
}

export function sameKey(a: PointKey, b: PointKey): boolean {
  const ka = Object.keys(a);
  return ka.length === Object.keys(b).length && ka.every((k) => k in b && same(a[k], b[k]));
}

/**
 * Whether a point is among the selected ones: nothing selected matches everything; otherwise some selected key
 * must share at least one column with the point and agree on every column they share.
 */
export function isSelected(key: PointKey, selected: readonly PointKey[]): boolean {
  if (!selected.length) return true;
  return selected.some((s) => {
    const shared = Object.keys(s).filter((c) => c in key);
    return shared.length > 0 && shared.every((c) => same(key[c], s[c]));
  });
}

/**
 * The point without values that cannot become filters: columns without a dataset field, report-only formulas (the
 * dashboard and details filters cannot use them) and the top N "Others" row. Null when nothing is left.
 */
export function filterablePoint(p: ChartPoint | null, query: QueryDefinition | null | undefined): ChartPoint | null {
  if (!p) return null;
  const formulas = new Set((query?.calculatedFields ?? []).map((c) => c.name));
  const others = !!query?.topN?.others;
  const values = p.values.filter((v) => !!v.column.field && !formulas.has(v.column.field) && !(others && v.value === 'Others'));
  if (!values.length) return null;
  return values.length === p.values.length ? p : point(values);
}

/**
 * Filters selecting the given point values, AND-ed per field: time-grained dates become a range (GTE the first day,
 * LT the day after the last period; right for timestamps too), other values IN (empty values IS_NULL when no other
 * value is selected, otherwise they are left out: IN cannot hold an empty value).
 */
export function pointFilters(values: readonly PointValue[]): QueryFilter[] {
  const byField = new Map<string, PointValue[]>();
  for (const v of values) {
    const field = v.column.field;
    if (!field) continue;
    byField.set(field, [...(byField.get(field) ?? []), v]);
  }
  const filters: QueryFilter[] = [];
  for (const [field, list] of byField) {
    const grained = list.filter((v) => v.column.timeGrain && !v.column.masked);
    if (grained.length) {
      const periods = grained.map((v) => periodOf(v.value, v.column.timeGrain!)).filter((p): p is Period => !!p);
      if (periods.length) {
        filters.push(...periodFilters(field, periods));
        continue;
      }
    }
    const present = list.map((v) => v.value).filter((v): v is string | number | boolean => v !== null && v !== undefined);
    const distinct = present.filter((v, i) => present.findIndex((x) => String(x) === String(v)) === i);
    filters.push(distinct.length ? { field, operator: 'IN', values: distinct } : { field, operator: 'IS_NULL', values: [] });
  }
  return filters;
}

type DataItem = number | null | unknown[] | { value?: unknown; itemStyle?: Record<string, unknown>; pointIndex?: number; children?: DataItem[] };

/**
 * The index of a mark in the chart's point list: the data item's own `pointIndex` when it has one (tree nodes and map
 * regions, which ECharts numbers its own way), else its data index.
 */
export function markIndex(data: unknown, dataIndex: number): number {
  const own = typeof data === 'object' && data !== null && !Array.isArray(data) ? (data as { pointIndex?: unknown }).pointIndex : undefined;
  return typeof own === 'number' ? own : dataIndex;
}

function dim(item: DataItem): DataItem {
  if (item === null || item === undefined) return item;
  if (typeof item === 'object' && !Array.isArray(item)) return { ...item, itemStyle: { ...(item.itemStyle ?? {}), opacity: DIMMED_OPACITY } };
  return { value: item, itemStyle: { opacity: DIMMED_OPACITY } };
}

/**
 * The option with every mark that is not selected faded (per data item style), so the clicked bar, slice or point
 * stands out while the rest stay readable. Unchanged when nothing is selected.
 */
export function highlightOption(option: EChartsOption, points: (ChartPoint | null)[][], selected: readonly PointKey[]): EChartsOption {
  if (!selected.length || !Array.isArray(option.series)) return option;
  const fade = (items: DataItem[], list: (ChartPoint | null)[]): DataItem[] =>
    items.map((item, j) => {
      const p = list[markIndex(item, j)];
      const kept = p && isSelected(pointKey(p), selected) ? item : dim(item);
      const children = item && typeof item === 'object' && !Array.isArray(item) ? item.children : undefined;
      return Array.isArray(children) && kept && typeof kept === 'object' ? { ...kept, children: fade(children, list) } : kept;
    });
  const series = (option.series as { type?: string; data?: DataItem[]; showSymbol?: boolean }[]).map((s, i) => {
    // Series without points (forecast, trend lines) are never faded.
    if (!Array.isArray(s.data) || !points[i]) return s;
    const data = fade(s.data, points[i]);
    return { ...s, data, ...(s.type === 'line' ? { showSymbol: true } : {}) };
  });
  return { ...option, series } as EChartsOption;
}

