// Analytics overlays added to a built cartesian option: reference lines (reference-lines.ts), a least-squares trend
// line and a Holt-Winters forecast (forecast.ts) with its prediction band. Pure functions over {option, input}.

import type { EChartsOption } from 'echarts';
import { CellValue, ResultColumn, TimeGrain, VisualType } from '@core/api/models';
import { ResolvedWells } from '../query/query-builder';
import { addPeriod, isoDate } from '../query/drill';
import type { ChartInput, SeriesData } from './chart-options';
import { axisTooltip, categoryLabel, escapeHtml, pivot, seriesColor } from './chart-options';
import { ForecastResult, GRAIN_SEASONS, detectSeason, fillGaps, forecastSeries, leastSquaresXY } from './forecast';
import { applyReferenceLines } from './reference-lines';
import { formatNumber } from './value-format';

export const TREND_VISUALS: readonly VisualType[] = ['LINE', 'AREA', 'COLUMN'];
export const FORECAST_VISUALS: readonly VisualType[] = ['LINE', 'AREA'];
/** Longest regular date series built for a forecast (a daily axis over five years). */
export const MAX_PERIODS = 2000;

export const FORECAST_ID = 'eb-forecast';
const LOWER_ID = 'eb-forecast-lower';
const BAND_ID = 'eb-forecast-band';

function isTemporal(column: ResultColumn | null): boolean {
  return !!column && !column.masked && (column.dataType === 'DATE' || column.dataType === 'TIMESTAMP');
}

export interface RegularSeries {
  dates: string[];
  values: (number | null)[];
}

/** The values on every period from the first to the last date (sorted; missing periods null); null without dates. */
export function regularSeries(categories: readonly CellValue[], values: readonly (number | null)[], grain: TimeGrain): RegularSeries | null {
  const byDate = new Map<string, number | null>();
  categories.forEach((c, i) => {
    const d = isoDate(c);
    if (!d) return;
    const v = values[i] ?? null;
    byDate.set(d, v === null ? (byDate.get(d) ?? null) : (byDate.get(d) ?? 0) + v);
  });
  const sorted = [...byDate.keys()].sort();
  if (!sorted.length) return null;
  const dates: string[] = [];
  const out: (number | null)[] = [];
  const last = sorted[sorted.length - 1];
  for (let d = sorted[0]; d <= last && dates.length < MAX_PERIODS; d = addPeriod(d, grain)) {
    dates.push(d);
    out.push(byDate.get(d) ?? null);
  }
  return { dates, values: out };
}

/** Why a forecast cannot be drawn for this chart, or null when it can. */
export function forecastBlocker(input: ChartInput, wells: ResolvedWells): string | null {
  if (!FORECAST_VISUALS.includes(input.type)) return 'Forecasts are drawn on line and area charts.';
  const cat = wells.category[0] !== undefined ? input.result.columns[wells.category[0]] : null;
  if (!isTemporal(cat) || !cat?.timeGrain) return 'A forecast needs a date grouped by day, week, month, quarter or year on the axis.';
  return null;
}

export interface ForecastPlan {
  base: SeriesData;
  seriesIndex: number;
  /** The last actual date and value (where the forecast line starts). */
  lastDate: string;
  lastValue: number;
  future: string[];
  result: ForecastResult;
  column: ResultColumn;
}

/** The forecast of the chosen (else first) series, or null when there is none to draw. */
export function forecastPlan(input: ChartInput, wells: ResolvedWells): ForecastPlan | null {
  const settings = input.options.forecast;
  if (!settings?.show || forecastBlocker(input, wells)) return null;
  const p = pivot(input.result, wells);
  const grain = p.categoryColumn!.timeGrain!;
  const chosen = settings.series ? p.series.findIndex((s) => s.key === settings.series) : -1;
  const seriesIndex = chosen >= 0 ? chosen : 0;
  const base = p.series[seriesIndex];
  if (!base || base.column.masked) return null;
  const regular = regularSeries(p.categories, base.values, grain);
  const filled = regular ? fillGaps(regular.values) : null;
  if (!regular || !filled) return null;
  const season =
    settings.seasonality === 'none' ? null : settings.seasonality === 'period' ? settings.period : detectSeason(filled, GRAIN_SEASONS[grain] ?? []);
  const result = forecastSeries(filled, { horizon: settings.horizon, confidence: settings.confidence, season });
  const lastDate = regular.dates[regular.dates.length - 1];
  const future: string[] = [];
  for (let i = 0, d = lastDate; i < result.forecast.length; i++) {
    d = addPeriod(d, grain);
    future.push(d);
  }
  return { base, seriesIndex, lastDate, lastValue: filled[filled.length - 1], future, result, column: base.column };
}

type AnySeries = Record<string, unknown>;
interface TooltipParam {
  seriesId?: string;
  seriesIndex?: number;
  dataIndex?: number;
  marker?: string;
  axisValueLabel?: string;
}

/** Adds the forecast line (dashed, legend "Forecast") and its shaded prediction band. */
export function applyForecast(option: EChartsOption, input: ChartInput, wells: ResolvedWells): EChartsOption {
  const plan = forecastPlan(input, wells);
  if (!plan || !plan.future.length) return option;
  const { options, palette } = input;
  const color = seriesColor(plan.base.key, plan.seriesIndex, options, palette) ?? '#6d4aff';
  const { forecast, lower, upper } = plan.result;
  const start: [string, number] = [plan.lastDate, plan.lastValue];
  const extra: AnySeries[] = [
    {
      id: FORECAST_ID,
      type: 'line',
      name: 'Forecast',
      data: [start, ...plan.future.map((d, i) => [d, forecast[i]])],
      lineStyle: { type: 'dashed', width: 2, color },
      itemStyle: { color },
      showSymbol: false,
      symbol: 'circle',
      z: 3,
    },
    {
      id: LOWER_ID,
      type: 'line',
      name: 'Forecast',
      data: [start, ...plan.future.map((d, i) => [d, lower[i]])],
      stack: BAND_ID,
      stackStrategy: 'all',
      lineStyle: { opacity: 0 },
      itemStyle: { color },
      symbol: 'none',
      silent: true,
    },
    {
      id: BAND_ID,
      type: 'line',
      name: 'Forecast',
      data: [[plan.lastDate, 0], ...plan.future.map((d, i) => [d, upper[i] - lower[i]])],
      stack: BAND_ID,
      stackStrategy: 'all',
      lineStyle: { opacity: 0 },
      areaStyle: { color, opacity: 0.16 },
      itemStyle: { color },
      symbol: 'none',
      silent: true,
    },
  ];
  const fmt = (v: number) => formatNumber(v, options.numberFormat, plan.column.format);
  const tooltip = { ...((option.tooltip as Record<string, unknown>) ?? {}) };
  const baseFormatter = tooltip['formatter'] as ((raw: unknown) => string) | undefined;
  const p = pivot(input.result, wells);
  tooltip['formatter'] = (raw: unknown) => {
    const params = (Array.isArray(raw) ? raw : [raw]) as TooltipParam[];
    const regular = params.filter((x) => !String(x.seriesId ?? '').startsWith(FORECAST_ID));
    const fc = params.find((x) => x.seriesId === FORECAST_ID);
    const k = fc?.dataIndex ?? 0;
    const head = regular.length
      ? baseFormatter
        ? baseFormatter(regular)
        : axisTooltip(regular, () => (v) => String(v))
      : `<strong>${escapeHtml(categoryLabel(plan.future[k - 1] ?? '', p.categoryColumn))}</strong>`;
    if (!fc || k < 1) return head;
    const marker = typeof fc.marker === 'string' ? fc.marker : '';
    const range = `${input.options.forecast!.confidence}% range ${fmt(lower[k - 1])} – ${fmt(upper[k - 1])}`;
    return `${head}<br>${marker}Forecast: <strong>${escapeHtml(fmt(forecast[k - 1]))}</strong> <span style="opacity:.7">(${escapeHtml(range)})</span>`;
  };
  const legend = { ...((option.legend as Record<string, unknown>) ?? {}), show: options.legend.show };
  return { ...option, legend, tooltip, series: [...((option.series as AnySeries[]) ?? []), ...extra] } as EChartsOption;
}

/** Adds one dashed least-squares line per series (LINE, AREA over periods or categories; COLUMN by category). */
export function applyTrendLine(option: EChartsOption, input: ChartInput, wells: ResolvedWells): EChartsOption {
  if (!input.options.trendLine?.show || !TREND_VISUALS.includes(input.type)) return option;
  const p = pivot(input.result, wells);
  const timeAxis = (input.type === 'LINE' || input.type === 'AREA') && isTemporal(p.categoryColumn);
  const grain = p.categoryColumn?.timeGrain ?? null;
  const several = p.series.length > 1;
  const extra: AnySeries[] = [];
  p.series.forEach((s, i) => {
    if (s.column.masked) return;
    let data: unknown[];
    if (timeAxis && grain) {
      const regular = regularSeries(p.categories, s.values, grain);
      if (!regular) return;
      const line = leastSquaresXY(regular.values.flatMap((v, x) => (v === null ? [] : [[x, v] as [number, number]])));
      if (!line) return;
      data = [regular.dates[0], regular.dates[regular.dates.length - 1]].map((d, j) => [d, line.intercept + line.slope * (j ? regular.dates.length - 1 : 0)]);
    } else if (timeAxis) {
      const pts = p.categories.flatMap((c, j) => {
        const t = Date.parse(String(c));
        return Number.isNaN(t) || s.values[j] === null ? [] : [[t, s.values[j]] as [number, number]];
      });
      const line = leastSquaresXY(pts);
      if (!line) return;
      const xs = pts.map((x) => x[0]);
      const ends = [Math.min(...xs), Math.max(...xs)];
      data = ends.map((t) => [new Date(t).toISOString(), line.intercept + line.slope * t]);
    } else {
      const line = leastSquaresXY(s.values.flatMap((v, x) => (v === null ? [] : [[x, v] as [number, number]])));
      if (!line) return;
      data = p.categories.map((_, x) => line.intercept + line.slope * x);
    }
    const color = seriesColor(s.key, i, input.options, input.palette);
    extra.push({
      id: `eb-trend-${i}`,
      type: 'line',
      name: several ? `${s.name} trend` : 'Trend',
      data,
      lineStyle: { type: 'dotted', width: 1.5, ...(color ? { color } : {}) },
      ...(color ? { itemStyle: { color } } : {}),
      symbol: 'none',
      showSymbol: false,
      silent: true,
      z: 1,
    });
  });
  if (!extra.length) return option;
  const legend = { ...((option.legend as Record<string, unknown>) ?? {}), show: input.options.legend.show };
  return { ...option, legend, series: [...((option.series as AnySeries[]) ?? []), ...extra] } as EChartsOption;
}

/** Reference lines, trend lines and the forecast, in that order. */
export function withAnalytics(option: EChartsOption, input: ChartInput, wells: ResolvedWells): EChartsOption {
  return applyForecast(applyTrendLine(applyReferenceLines(option, input, wells), input, wells), input, wells);
}

/** Notes about the overlays for under the chart (a forecast that cannot be drawn, or one that fell back). */
export function analyticsNotes(input: ChartInput, wells: ResolvedWells): string[] {
  if (!input.options.forecast?.show) return [];
  const blocker = forecastBlocker(input, wells);
  if (blocker) return [blocker];
  const plan = forecastPlan(input, wells);
  return plan?.result.warning ? [plan.result.warning] : [];
}
