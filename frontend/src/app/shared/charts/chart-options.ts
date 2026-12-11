// Pure builders from {visual, result} to an ECharts option (charts) or a view model (KPI, table). No DOM, no
// Angular: the palette comes in as an argument (chartPalette() reads it from the theme tokens).

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { ResolvedWells, resolveWells } from '../query/query-builder';
import { formatAxisNumber, formatCell, formatDateValue, formatNumber, toNumber } from './value-format';
import { NumberFormatOptions, VisualOptions } from './visual-options';

/** Series past this many are folded into "Other" (the categorical palette has 8 CVD-checked colours). */
export const MAX_SERIES = 8;
export const OTHER = 'Other';

export interface ChartInput {
  type: VisualType;
  options: VisualOptions;
  result: Pick<QueryResult, 'columns' | 'rows'>;
  palette: readonly string[];
}

export interface SeriesData {
  key: string;
  name: string;
  /** The result column of the values (its format is used). */
  column: ResultColumn;
  values: (number | null)[];
  /** COMBO: drawn as a line on the right axis. */
  line: boolean;
}

export interface Pivot {
  categoryColumn: ResultColumn | null;
  /** Raw category values, in first-seen order. */
  categories: CellValue[];
  series: SeriesData[];
}

const HORIZONTAL: readonly VisualType[] = ['BAR', 'STACKED_BAR'];

/** The label of a category / legend value (dates by time grain). */
export function categoryLabel(value: CellValue, column: ResultColumn | null): string {
  if (value === null || value === undefined) return '(Blank)';
  if (!column) return String(value);
  if (column.dataType === 'DATE' || column.dataType === 'TIMESTAMP') {
    return column.masked ? String(value) : formatDateValue(String(value), column.timeGrain);
  }
  if (column.dataType === 'BOOLEAN') return value === true || value === 'true' ? 'Yes' : 'No';
  // A top N "Others" row turns a date dimension into text: its dates still read as dates.
  if (column.timeGrain && !column.masked && /^\d{4}-\d{2}-\d{2}/.test(String(value))) return formatDateValue(String(value), column.timeGrain);
  return String(value);
}

function keyOf(value: CellValue): string {
  return value === null ? '\u0000null' : String(value);
}

/** Folds series past `max` into one "Other" series (keeps the largest by absolute total). */
export function foldSeries(series: SeriesData[], max = MAX_SERIES): SeriesData[] {
  if (series.length <= max) return series;
  const total = (s: SeriesData) => s.values.reduce<number>((sum, v) => sum + Math.abs(v ?? 0), 0);
  const ranked = [...series].sort((a, b) => total(b) - total(a));
  const keep = new Set(ranked.slice(0, max - 1).map((s) => s.key));
  const kept = series.filter((s) => keep.has(s.key));
  const rest = series.filter((s) => !keep.has(s.key));
  const length = series[0].values.length;
  const values = Array.from({ length }, (_, i) => {
    const parts = rest.map((s) => s.values[i]).filter((v): v is number => v !== null);
    return parts.length ? parts.reduce((a, b) => a + b, 0) : null;
  });
  return [...kept, { key: OTHER, name: OTHER, column: rest[0].column, values, line: rest[0].line }];
}

/**
 * Rows → categories × series. With a legend field: one series per legend value of the first measure.
 * Without: one series per measure. Repeated (category, series) pairs are summed.
 */
export function pivot(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): Pivot {
  const columns = result.columns;
  const catIndex = wells.category[0] ?? -1;
  const seriesIndex = wells.series[0] ?? -1;
  const categoryColumn = catIndex >= 0 ? columns[catIndex] : null;
  const categories: CellValue[] = [];
  const catPos = new Map<string, number>();
  const categoryOf = (row: CellValue[]) => {
    const value = catIndex >= 0 ? row[catIndex] : '';
    const key = keyOf(value);
    let pos = catPos.get(key);
    if (pos === undefined) {
      pos = categories.length;
      catPos.set(key, pos);
      categories.push(value);
    }
    return pos;
  };
  const add = (values: (number | null)[], pos: number, v: number | null) => {
    while (values.length <= pos) values.push(null);
    if (v !== null) values[pos] = (values[pos] ?? 0) + v;
  };

  if (seriesIndex >= 0 && wells.values.length) {
    const valueIndex = wells.values[0];
    const seriesColumn = columns[seriesIndex];
    const byKey = new Map<string, SeriesData>();
    for (const row of result.rows) {
      const pos = categoryOf(row);
      const raw = row[seriesIndex];
      const key = keyOf(raw);
      let s = byKey.get(key);
      if (!s) {
        s = { key: categoryLabel(raw, seriesColumn), name: categoryLabel(raw, seriesColumn), column: columns[valueIndex], values: [], line: false };
        byKey.set(key, s);
      }
      add(s.values, pos, toNumber(row[valueIndex]));
    }
    const series = [...byKey.values()].map((s) => ({ ...s, values: pad(s.values, categories.length) }));
    return { categoryColumn, categories, series: foldSeries(series) };
  }

  const measureSlots = [...wells.values.map((i) => ({ i, line: false })), ...wells.lineValues.map((i) => ({ i, line: true }))];
  const series: SeriesData[] = measureSlots.map(({ i, line }) => ({
    key: columns[i].name,
    name: columns[i].label,
    column: columns[i],
    values: [],
    line,
  }));
  for (const row of result.rows) {
    const pos = categoryOf(row);
    measureSlots.forEach(({ i }, s) => add(series[s].values, pos, toNumber(row[i])));
  }
  return { categoryColumn, categories, series: series.map((s) => ({ ...s, values: pad(s.values, categories.length) })) };
}

function pad(values: (number | null)[], length: number): (number | null)[] {
  return Array.from({ length }, (_, i) => values[i] ?? null);
}

export function seriesColor(key: string, index: number, options: VisualOptions, palette: readonly string[]): string | undefined {
  if (!palette.length) return undefined;
  const chosen = options.seriesColors[key];
  return palette[(chosen ?? index) % palette.length];
}

function legendOption(options: VisualOptions, count: number): EChartsOption['legend'] {
  const show = options.legend.show && count > 1;
  const position = options.legend.position;
  return {
    show,
    type: 'scroll',
    ...(position === 'right' ? { orient: 'vertical', right: 0, top: 'middle' } : position === 'top' ? { top: 0 } : { bottom: 0 }),
  };
}

function gridOption(options: VisualOptions, legendShown: boolean): Record<string, unknown> {
  const pos = options.legend.position;
  return {
    containLabel: true,
    left: 8,
    right: legendShown && pos === 'right' ? 120 : 16,
    top: legendShown && pos === 'top' ? 36 : 16,
    bottom: legendShown && pos === 'bottom' ? 36 : 8,
  };
}

function numberFormatter(format: NumberFormatOptions, column: ResultColumn | undefined) {
  return (value: unknown) => {
    const v = Array.isArray(value) ? value[value.length - 1] : value;
    return formatNumber(toNumber(v as CellValue), format, column?.format);
  };
}

/** Bar, column, stacked bar, line, area and combo. */
export function cartesianOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { type, options, palette } = input;
  const p = pivot(input.result, wells);
  const horizontal = HORIZONTAL.includes(type);
  const catCol = p.categoryColumn;
  const timeAxis = (type === 'LINE' || type === 'AREA') && !!catCol && !catCol.masked && (catCol.dataType === 'DATE' || catCol.dataType === 'TIMESTAMP');
  const firstBar = p.series.find((s) => !s.line)?.column ?? p.series[0]?.column;
  const firstLine = p.series.find((s) => s.line)?.column;
  const dual = type === 'COMBO' && p.series.some((s) => s.line) && p.series.some((s) => !s.line);
  const fmt = options.numberFormat;

  const categoryAxis: Record<string, unknown> = timeAxis
    ? { type: 'time', name: options.axis.xTitle ?? undefined, nameLocation: 'middle', nameGap: 28 }
    : {
        type: 'category',
        data: p.categories.map((c) => categoryLabel(c, catCol)),
        name: options.axis.xTitle ?? undefined,
        nameLocation: 'middle',
        nameGap: horizontal ? 80 : 28,
        axisLabel: { hideOverlap: true, width: horizontal ? 140 : 100, overflow: 'truncate' },
        inverse: horizontal,
      };
  const valueAxis = (column: ResultColumn | undefined, title: string | null, index = 0): Record<string, unknown> => ({
    type: 'value',
    name: title ?? undefined,
    nameLocation: 'middle',
    nameGap: horizontal ? 28 : 48,
    splitLine: { show: options.axis.gridLines && index === 0 },
    axisLabel: { formatter: (v: number) => formatAxisNumber(v, fmt, column?.format) },
  });
  const valueAxes = dual ? [valueAxis(firstBar, options.axis.yTitle), valueAxis(firstLine, null, 1)] : valueAxis(firstBar, options.axis.yTitle);

  const series = p.series.map((s, i) => {
    const isLine = type === 'LINE' || type === 'AREA' || (type === 'COMBO' && s.line);
    const color = seriesColor(s.key, i, options, palette);
    const data = timeAxis ? s.values.map((v, j) => [String(p.categories[j]), v]) : s.values;
    return {
      type: isLine ? 'line' : 'bar',
      name: s.name,
      data,
      ...(color ? { itemStyle: { color }, ...(isLine ? { lineStyle: { color } } : {}) } : {}),
      ...(type === 'STACKED_BAR' ? { stack: 'total' } : {}),
      ...(type === 'AREA' ? { areaStyle: { opacity: 0.25 } } : {}),
      ...(isLine ? { smooth: options.smooth, connectNulls: true, showSymbol: s.values.length <= 60 } : { barMaxWidth: 48 }),
      ...(dual && s.line ? { yAxisIndex: 1 } : {}),
      label: {
        show: options.dataLabels,
        position: type === 'STACKED_BAR' ? 'inside' : horizontal ? 'right' : 'top',
        formatter: (params: { value: unknown }) => numberFormatter(fmt, s.column)(params.value),
        fontSize: 11,
      },
      emphasis: { focus: 'series' },
    };
  });

  const legend = legendOption(options, series.length);
  return {
    animationDuration: 300,
    legend,
    grid: gridOption(options, !!(legend as { show?: boolean }).show),
    tooltip: {
      trigger: 'axis',
      confine: true,
      axisPointer: { type: isBarLike(type) ? 'shadow' : 'line' },
      // Each series in its own column's format (a "% of total" next to a sum reads as a percentage).
      formatter: (raw: unknown) => axisTooltip(raw, (i) => numberFormatter(fmt, p.series[i]?.column ?? firstBar)),
    },
    xAxis: horizontal ? valueAxes : categoryAxis,
    yAxis: horizontal ? categoryAxis : valueAxes,
    series,
  } as EChartsOption;
}

interface AxisTooltipParam {
  seriesIndex?: number;
  seriesName?: string;
  marker?: string;
  value?: unknown;
  axisValueLabel?: string;
}

/** Axis tooltip HTML: the category, then one line per series with its value formatted by `format(seriesIndex)`. */
export function axisTooltip(raw: unknown, format: (seriesIndex: number) => (value: unknown) => string): string {
  const params = (Array.isArray(raw) ? raw : [raw]) as AxisTooltipParam[];
  const head = params[0]?.axisValueLabel ?? '';
  const lines = params.map((p) => {
    const marker = typeof p.marker === 'string' ? p.marker : '';
    return `${marker}${escapeHtml(p.seriesName ?? '')}: <strong>${escapeHtml(format(p.seriesIndex ?? 0)(p.value))}</strong>`;
  });
  return [`<strong>${escapeHtml(head)}</strong>`, ...lines].join('<br>');
}

function isBarLike(type: VisualType): boolean {
  return type === 'BAR' || type === 'COLUMN' || type === 'STACKED_BAR' || type === 'COMBO';
}

/** Pie and donut: one slice per category value (past 8 folded into "Other"). */
export function pieOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const catIndex = wells.category[0] ?? -1;
  const valueIndex = wells.values[0] ?? -1;
  const catCol = catIndex >= 0 ? result.columns[catIndex] : null;
  const valueCol = valueIndex >= 0 ? result.columns[valueIndex] : undefined;
  const totals = new Map<string, { name: string; value: number }>();
  for (const row of result.rows) {
    const name = categoryLabel(catIndex >= 0 ? row[catIndex] : '', catCol);
    const value = toNumber(valueIndex >= 0 ? row[valueIndex] : null) ?? 0;
    const slot = totals.get(name) ?? { name, value: 0 };
    slot.value += value;
    totals.set(name, slot);
  }
  let slices = [...totals.values()];
  if (slices.length > MAX_SERIES) {
    const ranked = [...slices].sort((a, b) => Math.abs(b.value) - Math.abs(a.value));
    const rest = ranked.slice(MAX_SERIES - 1);
    slices = [...ranked.slice(0, MAX_SERIES - 1), { name: OTHER, value: rest.reduce((s, x) => s + x.value, 0) }];
  }
  const fmt = numberFormatter(options.numberFormat, valueCol);
  const data = slices.map((s, i) => {
    const color = seriesColor(s.name, i, options, palette);
    return { name: s.name, value: s.value, ...(color ? { itemStyle: { color } } : {}) };
  });
  const legend = legendOption(options, data.length);
  const right = options.legend.position === 'right' && (legend as { show?: boolean }).show;
  return {
    animationDuration: 300,
    legend,
    tooltip: { trigger: 'item', confine: true, valueFormatter: fmt },
    series: [
      {
        type: 'pie',
        name: valueCol?.label ?? '',
        radius: input.type === 'DONUT' ? ['45%', '70%'] : [0, '70%'],
        center: [right ? '40%' : '50%', options.legend.position === 'top' ? '55%' : '48%'],
        data,
        label: {
          show: options.dataLabels,
          formatter: (params: { name: string; value: unknown; percent: number }) => `${params.name}: ${fmt(params.value)} (${params.percent}%)`,
        },
        itemStyle: { borderWidth: 1, borderColor: 'transparent' },
        emphasis: { scale: true, scaleSize: 4 },
      },
    ],
  } as EChartsOption;
}

/** Scatter: X and Y measures, one point per detail value, optional legend splitting into series. */
export function scatterOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const cols = result.columns;
  const [xi, yi] = wells.values;
  const di = wells.category[0] ?? -1;
  const si = wells.series[0] ?? -1;
  const xCol = xi !== undefined ? cols[xi] : undefined;
  const yCol = yi !== undefined ? cols[yi] : undefined;
  const groups = new Map<string, { name: string; data: [number | null, number | null, string][] }>();
  for (const row of result.rows) {
    const group = si >= 0 ? categoryLabel(row[si], cols[si]) : yCol?.label ?? 'Values';
    const g = groups.get(group) ?? { name: group, data: [] };
    g.data.push([toNumber(xi !== undefined ? row[xi] : null), toNumber(yi !== undefined ? row[yi] : null), di >= 0 ? categoryLabel(row[di], cols[di]) : '']);
    groups.set(group, g);
  }
  const fmt = options.numberFormat;
  const series = [...groups.values()].slice(0, MAX_SERIES).map((g, i) => {
    const color = seriesColor(g.name, i, options, palette);
    return {
      type: 'scatter',
      name: g.name,
      data: g.data,
      symbolSize: 9,
      ...(color ? { itemStyle: { color, opacity: 0.85 } } : {}),
      label: { show: options.dataLabels, formatter: (p: { value: unknown[] }) => String(p.value[2] ?? ''), position: 'top', fontSize: 11 },
    };
  });
  const legend = legendOption(options, series.length);
  const axis = (col: ResultColumn | undefined, title: string | null) => ({
    type: 'value',
    scale: true,
    name: title ?? col?.label,
    nameLocation: 'middle',
    nameGap: 32,
    splitLine: { show: options.axis.gridLines },
    axisLabel: { formatter: (v: number) => formatAxisNumber(v, fmt, col?.format) },
  });
  return {
    animationDuration: 300,
    legend,
    grid: { ...gridOption(options, !!(legend as { show?: boolean }).show), left: 24, bottom: (legend as { show?: boolean }).show ? 48 : 28 },
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (p: { value: [number | null, number | null, string]; seriesName: string }) => {
        const [x, y, name] = p.value;
        const head = name || p.seriesName;
        return `<strong>${escapeHtml(head)}</strong><br>${escapeHtml(xCol?.label ?? 'X')}: ${formatNumber(x, fmt, xCol?.format)}<br>${escapeHtml(yCol?.label ?? 'Y')}: ${formatNumber(y, fmt, yCol?.format)}`;
      },
    },
    xAxis: axis(xCol, options.axis.xTitle),
    yAxis: axis(yCol, options.axis.yTitle),
    series,
  } as unknown as EChartsOption;
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);
}

/** The ECharts option of a chart visual, or null for visuals drawn in HTML (TABLE, KPI). */
export function buildChartOption(input: ChartInput): EChartsOption | null {
  const wells = resolveWells(input.type, input.options.wells, input.result);
  switch (input.type) {
    case 'TABLE':
    case 'KPI':
      return null;
    case 'PIE':
    case 'DONUT':
      return pieOption(input, wells);
    case 'SCATTER':
      return scatterOption(input, wells);
    default:
      return cartesianOption(input, wells);
  }
}

export interface KpiModel {
  label: string;
  value: string;
  raw: number | null;
  masked: boolean;
}

/** KPI card: the first value of the first measure. */
export function kpiModel(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions): KpiModel | null {
  const wells = resolveWells('KPI', options.wells, result);
  const index = wells.values[0] ?? result.columns.findIndex((c) => c.role === 'MEASURE');
  if (index < 0 || index === undefined) return null;
  const column = result.columns[index];
  const raw = result.rows.length ? toNumber(result.rows[0][index]) : null;
  return { label: column.label, value: formatNumber(raw, options.numberFormat, column.format), raw, masked: column.masked };
}

export interface TableModel {
  columns: { label: string; numeric: boolean; masked: boolean; name: string }[];
  rows: string[][];
}

/** Table visual: every result column, formatted. */
export function tableModel(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions): TableModel {
  return {
    columns: result.columns.map((c) => ({ label: c.label, name: c.name, numeric: c.dataType === 'NUMBER' && !c.masked, masked: c.masked })),
    rows: result.rows.map((row) => result.columns.map((c, i) => formatCell(row[i], c, options.numberFormat))),
  };
}

/** Series names the colour picker offers (legend values or measures), after folding. */
export function seriesNames(type: VisualType, options: VisualOptions, result: Pick<QueryResult, 'columns' | 'rows'>): { key: string; name: string }[] {
  const wells = resolveWells(type, options.wells, result);
  if (type === 'TABLE' || type === 'KPI') return [];
  if (type === 'PIE' || type === 'DONUT') {
    const option = pieOption({ type, options, result, palette: [] }, wells);
    const data = ((option.series as { data: { name: string }[] }[])[0]?.data ?? []) as { name: string }[];
    return data.map((d) => ({ key: d.name, name: d.name }));
  }
  if (type === 'SCATTER') {
    const option = scatterOption({ type, options, result, palette: [] }, wells);
    return (option.series as { name: string }[]).map((s) => ({ key: s.name, name: s.name }));
  }
  return pivot(result, wells).series.map((s) => ({ key: s.key, name: s.name }));
}
