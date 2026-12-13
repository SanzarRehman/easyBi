// Pure builders from {visual, result} to an ECharts option (charts) or a view model (KPI, table). No DOM, no
// Angular: the palette comes in as an argument (chartPalette() reads it from the theme tokens).

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { ResolvedWells, resolveWells } from '../query/query-builder';
import { formatAxisNumber, formatCell, formatNumber, toNumber } from './value-format';
import { categoryLabel, escapeHtml } from './chart-labels';
import { CellFormat, evaluateCell, itemsForColumn, kpiColor, statsOf } from './conditional-format';
import { NumberFormatOptions, VisualOptions, tableSettings } from './visual-options';
import { withAnalytics } from './chart-analytics';
import { funnelOption, funnelStages } from './types/funnel';
import { gaugeOption } from './types/gauge';
import { heatmapOption } from './types/heatmap';
import { mapOption } from './types/map';
import { treemapOption, treemapTree } from './types/treemap';
import { waterfallOption } from './types/waterfall';
import type { CountryIndex } from './types/world-map';

/** Series past this many are folded into "Other" (the categorical palette has 8 CVD-checked colours). */
export const MAX_SERIES = 8;
export const OTHER = 'Other';

export interface ChartInput {
  type: VisualType;
  options: VisualOptions;
  result: Pick<QueryResult, 'columns' | 'rows'>;
  palette: readonly string[];
  /** MAP only: the loaded world map (types/world-map.ts); the map is empty until it is there. */
  geo?: CountryIndex | null;
}

export interface SeriesData {
  key: string;
  name: string;
  /** The result column of the values (its format is used). */
  column: ResultColumn;
  values: (number | null)[];
  /** COMBO: drawn as a line on the right axis. */
  line: boolean;
  /** The raw legend value of a series split by a legend field (absent for measure series and the folded "Other"). */
  raw?: CellValue;
}

export interface Pivot {
  categoryColumn: ResultColumn | null;
  /** Raw category values, in first-seen order. */
  categories: CellValue[];
  series: SeriesData[];
}

export { categoryLabel, escapeHtml } from './chart-labels';

const HORIZONTAL: readonly VisualType[] = ['BAR', 'STACKED_BAR'];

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
        s = { key: categoryLabel(raw, seriesColumn), name: categoryLabel(raw, seriesColumn), column: columns[valueIndex], values: [], line: false, raw };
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

export interface PieSlice {
  name: string;
  value: number;
  /** The raw category value (absent for the folded "Other" slice). */
  raw?: CellValue;
}

/** The slices of a pie or donut: one per category label, summed, past 8 folded into "Other". */
export function pieSlices(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): PieSlice[] {
  const catIndex = wells.category[0] ?? -1;
  const valueIndex = wells.values[0] ?? -1;
  const catCol = catIndex >= 0 ? result.columns[catIndex] : null;
  const totals = new Map<string, PieSlice>();
  for (const row of result.rows) {
    const raw = catIndex >= 0 ? row[catIndex] : '';
    const name = categoryLabel(raw, catCol);
    const value = toNumber(valueIndex >= 0 ? row[valueIndex] : null) ?? 0;
    const slot = totals.get(name) ?? { name, value: 0, raw };
    slot.value += value;
    totals.set(name, slot);
  }
  const slices = [...totals.values()];
  if (slices.length <= MAX_SERIES) return slices;
  const ranked = [...slices].sort((a, b) => Math.abs(b.value) - Math.abs(a.value));
  const rest = ranked.slice(MAX_SERIES - 1);
  return [...ranked.slice(0, MAX_SERIES - 1), { name: OTHER, value: rest.reduce((s, x) => s + x.value, 0) }];
}

/** Pie and donut: one slice per category value (past 8 folded into "Other"). */
export function pieOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const valueIndex = wells.values[0] ?? -1;
  const valueCol = valueIndex >= 0 ? result.columns[valueIndex] : undefined;
  const slices = pieSlices(result, wells);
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

export interface ScatterGroup {
  name: string;
  data: [number | null, number | null, string][];
  /** The result row of each point, in data order. */
  rows: number[];
}

/** Scatter series: one per legend value (or one), at most 8, each point remembering its result row. */
export function scatterGroups(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): ScatterGroup[] {
  const cols = result.columns;
  const [xi, yi] = wells.values;
  const di = wells.category[0] ?? -1;
  const si = wells.series[0] ?? -1;
  const yCol = yi !== undefined ? cols[yi] : undefined;
  const groups = new Map<string, ScatterGroup>();
  result.rows.forEach((row, r) => {
    const group = si >= 0 ? categoryLabel(row[si], cols[si]) : yCol?.label ?? 'Values';
    const g = groups.get(group) ?? { name: group, data: [], rows: [] };
    g.data.push([toNumber(xi !== undefined ? row[xi] : null), toNumber(yi !== undefined ? row[yi] : null), di >= 0 ? categoryLabel(row[di], cols[di]) : '']);
    g.rows.push(r);
    groups.set(group, g);
  });
  return [...groups.values()].slice(0, MAX_SERIES);
}

/** Scatter: X and Y measures, one point per detail value, optional legend splitting into series. */
export function scatterOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const cols = result.columns;
  const [xi, yi] = wells.values;
  const xCol = xi !== undefined ? cols[xi] : undefined;
  const yCol = yi !== undefined ? cols[yi] : undefined;
  const fmt = options.numberFormat;
  const series = scatterGroups(result, wells).map((g, i) => {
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

/** Chart visuals without per-series colours (their own colour settings or a colour scale). */
const NO_SERIES_COLORS: readonly VisualType[] = ['GAUGE', 'WATERFALL', 'HEATMAP', 'MAP'];

/** Visuals drawn in HTML rather than ECharts. */
export const HTML_VISUALS: readonly VisualType[] = ['TABLE', 'KPI', 'MATRIX'];

/** The ECharts option of a chart visual, or null for visuals drawn in HTML (TABLE, KPI, MATRIX). */
export function buildChartOption(input: ChartInput): EChartsOption | null {
  if (HTML_VISUALS.includes(input.type)) return null;
  const wells = resolveWells(input.type, input.options.wells, input.result);
  switch (input.type) {
    case 'PIE':
    case 'DONUT':
      return pieOption(input, wells);
    case 'SCATTER':
      return withAnalytics(scatterOption(input, wells), input, wells);
    case 'GAUGE':
      return gaugeOption(input, wells);
    case 'FUNNEL':
      return funnelOption(input, wells);
    case 'TREEMAP':
      return treemapOption(input, wells);
    case 'WATERFALL':
      return waterfallOption(input, wells);
    case 'HEATMAP':
      return heatmapOption(input, wells);
    case 'MAP':
      return mapOption(input, wells);
    default:
      return withAnalytics(cartesianOption(input, wells), input, wells);
  }
}

export interface KpiModel {
  label: string;
  value: string;
  raw: number | null;
  masked: boolean;
  /** From the KPI target rule of conditional formatting; null without one. */
  color: string | null;
}

/** KPI card: the first value of the first measure. */
export function kpiModel(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions): KpiModel | null {
  const wells = resolveWells('KPI', options.wells, result);
  const index = wells.values[0] ?? result.columns.findIndex((c) => c.role === 'MEASURE');
  if (index < 0 || index === undefined) return null;
  const column = result.columns[index];
  const raw = result.rows.length ? toNumber(result.rows[0][index]) : null;
  return {
    label: column.label,
    value: formatNumber(raw, options.numberFormat, column.format),
    raw,
    masked: column.masked,
    color: column.masked ? null : kpiColor(options.conditionalFormatting?.kpi, raw),
  };
}

export interface TableModel {
  columns: { label: string; numeric: boolean; masked: boolean; name: string }[];
  rows: string[][];
  /** Conditional formatting per cell (null: none); empty when the visual has none. */
  formats: (CellFormat | null)[][];
  /** The total row (server-computed grand total), when the table asks for one and the result has it. */
  total: string[] | null;
}

/** Table visual: every result column, formatted, with conditional formatting and the optional total row. */
export function tableModel(result: Pick<QueryResult, 'columns' | 'rows' | 'totals'>, options: VisualOptions): TableModel {
  const cf = options.conditionalFormatting ?? null;
  const rules = result.columns.map((c) => {
    const items = itemsForColumn(cf, c);
    return items.length ? { items, stats: statsOf(result.rows.map((r) => toNumber(r[result.columns.indexOf(c)]))) } : null;
  });
  const formats = rules.some(Boolean)
    ? result.rows.map((row) => result.columns.map((_, i) => (rules[i] ? evaluateCell(rules[i]!.items, toNumber(row[i]), rules[i]!.stats) : null)))
    : [];
  const grand = tableSettings(options).totals ? result.totals?.find((t) => t.groupedBy.length === 0)?.rows[0] : undefined;
  const firstDim = result.columns.findIndex((c) => c.role === 'DIMENSION');
  const total = grand
    ? result.columns.map((c, i) => (c.role === 'MEASURE' ? formatCell(grand[i], c, options.numberFormat) : i === firstDim ? 'Total' : ''))
    : null;
  return {
    columns: result.columns.map((c) => ({ label: c.label, name: c.name, numeric: c.dataType === 'NUMBER' && !c.masked, masked: c.masked })),
    rows: result.rows.map((row) => result.columns.map((c, i) => formatCell(row[i], c, options.numberFormat))),
    formats,
    total,
  };
}

/** Series names the colour picker offers (legend values or measures), after folding. */
export function seriesNames(type: VisualType, options: VisualOptions, result: Pick<QueryResult, 'columns' | 'rows'>): { key: string; name: string }[] {
  const wells = resolveWells(type, options.wells, result);
  if (HTML_VISUALS.includes(type)) return [];
  if (type === 'PIE' || type === 'DONUT') {
    const option = pieOption({ type, options, result, palette: [] }, wells);
    const data = ((option.series as { data: { name: string }[] }[])[0]?.data ?? []) as { name: string }[];
    return data.map((d) => ({ key: d.name, name: d.name }));
  }
  if (type === 'SCATTER') {
    const option = scatterOption({ type, options, result, palette: [] }, wells);
    return (option.series as { name: string }[]).map((s) => ({ key: s.name, name: s.name }));
  }
  if (type === 'FUNNEL') return funnelStages(result, options, wells).map((s) => ({ key: s.name, name: s.name }));
  if (type === 'TREEMAP') return treemapTree(result, wells).nodes.slice(0, 24).map((n) => ({ key: n.name, name: n.name }));
  if (NO_SERIES_COLORS.includes(type)) return [];
  return pivot(result, wells).series.map((s) => ({ key: s.key, name: s.name }));
}
