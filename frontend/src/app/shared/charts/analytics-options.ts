// Analytics overlays of cartesian charts, stored as optional groups of `visual.options`: reference lines and bands
// (BAR, COLUMN, LINE, AREA, STACKED_BAR, COMBO, SCATTER), a least-squares trend line (LINE, AREA, COLUMN) and a
// forecast (LINE, AREA over a time-grained date). Pure: the stored shapes and their normalisation.
//
// referenceLines (versioned):
// { v: 1, lines: ReferenceLine[] }            at most 10 lines, drawn in order
// ReferenceLine = {
//   kind: 'constant' | 'average' | 'median' | 'min' | 'max' | 'percentile' | 'band',
//   value: number | null,        // constant: the value
//   percentile: number | null,   // percentile: N (1–99)
//   from: number | null, to: number | null,   // band: the range shaded
//   measure: string | null,      // dynamic lines: the result column (e.g. amount__sum); null = the first measure
//                                // (SCATTER: Y). Computed from the rows shown (the visible result).
//   axis: 'value' | 'x',         // SCATTER only: 'x' draws against the X measure (vertical line)
//   label: string | null,        // null = "Average: 1,234" etc.
//   color: '#rrggbb' | null,     // null = the theme's ink-grey
//   style: 'solid' | 'dashed' | 'dotted',
// }
//
// trendLine: { show: boolean }   one least-squares line per series (LINE, AREA, COLUMN)
//
// forecast (versioned):
// { v: 1, show: boolean,
//   horizon: number,              // periods ahead, 1–60 (default 6)
//   confidence: 80 | 95,          // prediction interval (default 95)
//   seasonality: 'auto' | 'none' | 'period',
//   period: number | null,        // seasonality 'period': the season length in periods (2–366)
//   series: string | null }       // the series key to forecast; null = the first series
// Holt-Winters additive (shared/charts/forecast.ts); LINE / AREA only, x axis a date with a time grain.

import { hexColor } from './conditional-format';

export const REFERENCE_LINES_VERSION = 1;
export const FORECAST_VERSION = 1;
export const MAX_REFERENCE_LINES = 10;
export const MAX_HORIZON = 60;

export type ReferenceKind = 'constant' | 'average' | 'median' | 'min' | 'max' | 'percentile' | 'band';
export type LineStyle = 'solid' | 'dashed' | 'dotted';

export interface ReferenceLine {
  kind: ReferenceKind;
  value: number | null;
  percentile: number | null;
  from: number | null;
  to: number | null;
  measure: string | null;
  axis: 'value' | 'x';
  label: string | null;
  color: string | null;
  style: LineStyle;
}

export interface ReferenceLines {
  v: 1;
  lines: ReferenceLine[];
}

export interface TrendLineSettings {
  show: boolean;
}

export type Seasonality = 'auto' | 'none' | 'period';

export interface ForecastSettings {
  v: 1;
  show: boolean;
  horizon: number;
  confidence: 80 | 95;
  seasonality: Seasonality;
  period: number | null;
  series: string | null;
}

export interface AnalyticsSettings {
  referenceLines?: ReferenceLines;
  trendLine?: TrendLineSettings;
  forecast?: ForecastSettings;
}

export const REFERENCE_KINDS: readonly { value: ReferenceKind; label: string }[] = [
  { value: 'constant', label: 'Constant line' },
  { value: 'average', label: 'Average' },
  { value: 'median', label: 'Median' },
  { value: 'min', label: 'Minimum' },
  { value: 'max', label: 'Maximum' },
  { value: 'percentile', label: 'Percentile' },
  { value: 'band', label: 'Target band' },
];

/** Dynamic kinds compute their value from a measure of the result. */
export const DYNAMIC_KINDS: readonly ReferenceKind[] = ['average', 'median', 'min', 'max', 'percentile'];

type Loose = Record<string, unknown>;

function obj(value: unknown): Loose {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Loose) : {};
}

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

function text(value: unknown, max: number): string | null {
  return typeof value === 'string' && value.trim() ? value.trim().slice(0, max) : null;
}

export function newReferenceLine(kind: ReferenceKind): ReferenceLine {
  return {
    kind,
    value: kind === 'constant' ? 0 : null,
    percentile: kind === 'percentile' ? 90 : null,
    from: kind === 'band' ? 0 : null,
    to: kind === 'band' ? 0 : null,
    measure: null,
    axis: 'value',
    label: null,
    color: null,
    style: kind === 'band' ? 'solid' : 'dashed',
  };
}

export function defaultForecast(): ForecastSettings {
  return { v: 1, show: true, horizon: 6, confidence: 95, seasonality: 'auto', period: null, series: null };
}

function referenceLine(raw: unknown): ReferenceLine | null {
  const l = obj(raw);
  const kind = REFERENCE_KINDS.find((k) => k.value === l['kind'])?.value;
  if (!kind) return null;
  const percentile = num(l['percentile']);
  const style = l['style'];
  return {
    kind,
    value: num(l['value']),
    percentile: percentile === null ? (kind === 'percentile' ? 90 : null) : Math.min(99, Math.max(1, Math.round(percentile))),
    from: num(l['from']),
    to: num(l['to']),
    measure: text(l['measure'], 200),
    axis: l['axis'] === 'x' ? 'x' : 'value',
    label: text(l['label'], 80),
    color: hexColor(l['color']),
    style: style === 'solid' || style === 'dotted' ? style : 'dashed',
  };
}

export function normalizeReferenceLines(raw: unknown): ReferenceLines | null {
  const source = obj(raw);
  if (!Array.isArray(source['lines'])) return null;
  const lines = source['lines']
    .map(referenceLine)
    .filter((l): l is ReferenceLine => l !== null)
    .slice(0, MAX_REFERENCE_LINES);
  return lines.length ? { v: 1, lines } : null;
}

export function normalizeForecast(raw: unknown): ForecastSettings {
  const f = obj(raw);
  const d = defaultForecast();
  const horizon = num(f['horizon']);
  const period = num(f['period']);
  const seasonality = f['seasonality'];
  return {
    v: 1,
    show: typeof f['show'] === 'boolean' ? f['show'] : true,
    horizon: horizon === null ? d.horizon : Math.min(MAX_HORIZON, Math.max(1, Math.round(horizon))),
    confidence: f['confidence'] === 80 ? 80 : 95,
    seasonality: seasonality === 'none' || seasonality === 'period' ? seasonality : 'auto',
    period: period === null ? null : Math.min(366, Math.max(2, Math.round(period))),
    series: text(f['series'], 200),
  };
}

/** The analytics groups the stored options have (only those present), normalised. */
export function normalizeAnalytics(source: Loose): AnalyticsSettings {
  const out: AnalyticsSettings = {};
  const lines = normalizeReferenceLines(source['referenceLines']);
  if (lines) out.referenceLines = lines;
  if (source['trendLine'] !== undefined) out.trendLine = { show: obj(source['trendLine'])['show'] === true };
  if (source['forecast'] !== undefined) out.forecast = normalizeForecast(source['forecast']);
  return out;
}
