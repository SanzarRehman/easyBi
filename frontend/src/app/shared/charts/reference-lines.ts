// Reference lines and target bands on cartesian charts (options.referenceLines, see analytics-options.ts): constant
// values, statistics of a measure over the rows shown (average, median, min, max, percentile N) and shaded bands.
// Pure: resolving the lines against a result, and adding them to an ECharts option as markLine / markArea.

import type { EChartsOption } from 'echarts';
import { VisualType } from '@core/api/models';
import { ResolvedWells } from '../query/query-builder';
import { DYNAMIC_KINDS, ReferenceLine } from './analytics-options';
import type { ChartInput } from './chart-options';
import { pivot } from './chart-options';
import { niceDown, niceUp } from './nice-number';
import { formatNumber, toNumber } from './value-format';

/** The visuals reference lines apply to. */
export const REFERENCE_LINE_VISUALS: readonly VisualType[] = ['BAR', 'COLUMN', 'LINE', 'AREA', 'STACKED_BAR', 'COMBO', 'SCATTER'];

/** Lines without a colour of their own: a neutral grey that reads on light and dark surfaces. */
export const REFERENCE_GREY = '#8a879f';

/** Percentile p (0–100) by linear interpolation between the closest ranks (Excel PERCENTILE.INC); null when empty. */
export function percentile(values: readonly number[], p: number): number | null {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const rank = (Math.min(100, Math.max(0, p)) / 100) * (sorted.length - 1);
  const lo = Math.floor(rank);
  const hi = Math.ceil(rank);
  return sorted[lo] + (sorted[hi] - sorted[lo]) * (rank - lo);
}

/** The value of a dynamic line over the given values (null when there are none). */
export function statistic(line: Pick<ReferenceLine, 'kind' | 'percentile'>, values: readonly number[]): number | null {
  if (!values.length) return null;
  switch (line.kind) {
    case 'average':
      return values.reduce((a, b) => a + b, 0) / values.length;
    case 'median':
      return percentile(values, 50);
    case 'min':
      return Math.min(...values);
    case 'max':
      return Math.max(...values);
    case 'percentile':
      return percentile(values, line.percentile ?? 90);
    default:
      return null;
  }
}

export interface ResolvedLine {
  line: ReferenceLine;
  /** A line's value, or a band's start. */
  value: number;
  /** A band's end (null for lines). */
  to: number | null;
  text: string;
  /** The option series the line is attached to (its axis is the series' value axis). */
  seriesIndex: number;
  /** SCATTER lines against the X measure are vertical. */
  vertical: boolean;
}

const KIND_TEXT: Record<string, string> = { average: 'Average', median: 'Median', min: 'Min', max: 'Max' };

/** The lines of the options resolved against the result: values computed, series chosen; unusable lines dropped. */
export function resolveReferenceLines(input: ChartInput, wells: ResolvedWells): ResolvedLine[] {
  const lines = input.options.referenceLines?.lines ?? [];
  if (!lines.length || !REFERENCE_LINE_VISUALS.includes(input.type)) return [];
  const cols = input.result.columns;
  const scatter = input.type === 'SCATTER';
  const measures = scatter ? wells.values.slice(0, 2) : [...wells.values, ...wells.lineValues];
  if (!measures.length) return [];
  const seriesColumns = scatter ? [] : pivot(input.result, wells).series.map((s) => s.column.name);
  const defaultMeasure = scatter ? (measures[1] ?? measures[0]) : measures[0];
  const fmt = input.options.numberFormat;
  const out: ResolvedLine[] = [];
  for (const line of lines) {
    const named = line.measure ? measures.find((i) => cols[i].name === line.measure) : undefined;
    const index = named ?? defaultMeasure;
    const column = cols[index];
    const vertical = scatter && (line.kind === 'constant' || line.kind === 'band' ? line.axis === 'x' : index === measures[0] && measures.length > 1);
    const seriesIndex = scatter ? 0 : Math.max(0, seriesColumns.indexOf(column.name));
    const format = (v: number) => formatNumber(v, fmt, column.format);
    if (line.kind === 'band') {
      if (line.from === null || line.to === null) continue;
      const [from, to] = line.from <= line.to ? [line.from, line.to] : [line.to, line.from];
      out.push({ line, value: from, to, text: line.label ?? `${format(from)} – ${format(to)}`, seriesIndex, vertical });
      continue;
    }
    let value: number | null;
    if (line.kind === 'constant') {
      value = line.value;
    } else {
      if (!DYNAMIC_KINDS.includes(line.kind) || column.masked) continue;
      const values = input.result.rows.map((r) => toNumber(r[index])).filter((v): v is number => v !== null);
      value = statistic(line, values);
    }
    if (value === null) continue;
    const name = line.kind === 'constant' ? null : line.kind === 'percentile' ? `P${line.percentile ?? 90}` : KIND_TEXT[line.kind];
    const text = line.label ?? (name ? `${name}: ${format(value)}` : format(value));
    out.push({ line, value, to: null, text, seriesIndex, vertical });
  }
  return out;
}

type AnySeries = Record<string, unknown> & { yAxisIndex?: number; markLine?: { data?: unknown[] }; markArea?: { data?: unknown[] } };
type AnyAxis = Record<string, unknown>;

/** The data extent of each value axis (stacked bars by their stack totals). */
function dataExtent(input: ChartInput, wells: ResolvedWells, vertical: boolean): { min: number; max: number } {
  let min = 0;
  let max = 0;
  const visit = (v: number | null) => {
    if (v === null) return;
    min = Math.min(min, v);
    max = Math.max(max, v);
  };
  if (input.type === 'SCATTER') {
    const index = vertical ? wells.values[0] : (wells.values[1] ?? wells.values[0]);
    input.result.rows.forEach((r) => visit(toNumber(r[index])));
    return { min, max };
  }
  const p = pivot(input.result, wells);
  if (input.type === 'STACKED_BAR') {
    p.categories.forEach((_, j) => {
      visit(p.series.reduce((s, x) => s + Math.max(0, x.values[j] ?? 0), 0));
      visit(p.series.reduce((s, x) => s + Math.min(0, x.values[j] ?? 0), 0));
    });
  } else {
    p.series.forEach((s) => s.values.forEach(visit));
  }
  return { min, max };
}

/** Extends an axis so lines outside the data stay visible (only when needed: otherwise ECharts' own rounding). */
function stretch(axis: AnyAxis | undefined, refMin: number, refMax: number, extent: { min: number; max: number }): void {
  if (!axis) return;
  if (refMax > extent.max) axis['max'] = (e: { max: number }) => niceUp(Math.max(e.max, refMax));
  if (refMin < extent.min) axis['min'] = (e: { min: number }) => niceDown(Math.min(e.min, refMin));
}

/** The option with the reference lines and bands drawn (unchanged when there are none). */
export function applyReferenceLines(option: EChartsOption, input: ChartInput, wells: ResolvedWells): EChartsOption {
  const resolved = resolveReferenceLines(input, wells);
  const series = option.series as AnySeries[] | undefined;
  if (!resolved.length || !Array.isArray(series) || !series.length) return option;
  const horizontal = input.type === 'BAR' || input.type === 'STACKED_BAR';
  const next = series.map((s) => ({ ...s }));
  const axes = { x: option.xAxis as AnyAxis | AnyAxis[] | undefined, y: option.yAxis as AnyAxis | AnyAxis[] | undefined };
  const copyAxes = (a: AnyAxis | AnyAxis[] | undefined) => (Array.isArray(a) ? a.map((x) => ({ ...x })) : a ? { ...a } : a);
  const xAxis = copyAxes(axes.x);
  const yAxis = copyAxes(axes.y);
  const ranges = new Map<string, { min: number; max: number; vertical: boolean; axisIndex: number; onX: boolean }>();
  for (const r of resolved) {
    const s = next[r.seriesIndex] ?? next[0];
    const onX = horizontal || r.vertical;
    const key = onX ? 'xAxis' : 'yAxis';
    const color = r.line.color ?? REFERENCE_GREY;
    if (r.to !== null) {
      const area = { ...(s.markArea ?? {}), silent: true, data: [...(s.markArea?.data ?? [])] };
      area.data.push([
        { name: r.text, [key]: r.value, itemStyle: { color, opacity: 0.14 }, label: { color, fontSize: 11, position: onX ? 'insideTop' : 'insideTopLeft' } },
        { [key]: r.to },
      ]);
      s.markArea = area;
    } else {
      const ml = { ...(s.markLine ?? {}), silent: true, symbol: 'none', data: [...(s.markLine?.data ?? [])] };
      ml.data.push({
        name: r.text,
        [key]: r.value,
        lineStyle: { color, type: r.line.style, width: 1.5 },
        label: { formatter: r.text, color, fontSize: 11, position: 'insideEndTop' },
      });
      s.markLine = ml;
    }
    const axisIndex = onX ? 0 : (s.yAxisIndex ?? 0);
    const rangeKey = `${onX ? 'x' : 'y'}${axisIndex}`;
    const range = ranges.get(rangeKey) ?? { min: Infinity, max: -Infinity, vertical: r.vertical, axisIndex, onX };
    range.min = Math.min(range.min, r.value, r.to ?? r.value);
    range.max = Math.max(range.max, r.value, r.to ?? r.value);
    ranges.set(rangeKey, range);
  }
  for (const range of ranges.values()) {
    const target = range.onX ? xAxis : yAxis;
    const axis = Array.isArray(target) ? target[range.axisIndex] : target;
    // Dual-axis COMBO: only the left axis is stretched against all values (lines on the right axis keep its own).
    if (range.axisIndex > 0) continue;
    stretch(axis, range.min, range.max, dataExtent(input, wells, range.vertical));
  }
  return { ...option, series: next, xAxis, yAxis } as EChartsOption;
}
