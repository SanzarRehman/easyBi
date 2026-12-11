// The shape of `report.visual.options`, owned by the frontend (the backend only checks `visual.type`).
// Versioned: every saved object carries `v`. The designer writes the current version; the viewer and dashboards
// read any version through `normalizeOptions()`, which fills defaults and migrates older shapes. Bump
// VISUAL_OPTIONS_VERSION and add a migration step when a change is not backwards compatible.
//
// v1:
// {
//   v: 1,
//   wells: {                      // which dataset fields play which part; the query is derived from them
//     category:   WellItem[],     // Axis / Category / Rows (dimensions)
//     series:     WellItem[],     // Legend (one dimension, splits values into series)
//     values:     WellItem[],     // Values (measures); COMBO: the column (bar) values
//     lineValues: WellItem[],     // COMBO only: line values (measures)
//   },
//   title:   { show: boolean, text: string | null },      // text null = the report name
//   legend:  { show: boolean, position: 'top' | 'bottom' | 'right' },
//   dataLabels: boolean,
//   numberFormat: { style: 'auto' | 'number' | 'compact' | 'percent' | 'currency', decimals: number | null, currency: string },
//   seriesColors: { [seriesName: string]: number },       // index into the categorical palette (0–7), follows the theme
//   axis: { xTitle: string | null, yTitle: string | null, gridLines: boolean },
//   smooth: boolean,                                     // LINE / AREA / COMBO lines
// }
// WellItem = { field: string | null, aggregation?: QueryAggregation | null, timeGrain?: TimeGrain | null,
//              modifier?: MeasureModifier | null }
//   field null + aggregation COUNT = "Row count". `modifier` ("Show value as", measures only) was added in wave 7
//   without a version bump: it is optional and older options simply have none.

import { MeasureModifier, QueryAggregation, TimeGrain, VisualType } from '@core/api/models';
import { normalizeModifier } from '../query/modifiers';

export const VISUAL_OPTIONS_VERSION = 1;

export type WellId = 'category' | 'series' | 'values' | 'lineValues';
export type WellKind = 'dimension' | 'measure';
export type LegendPosition = 'top' | 'bottom' | 'right';
export type NumberStyle = 'auto' | 'number' | 'compact' | 'percent' | 'currency';

export interface WellItem {
  field: string | null;
  aggregation?: QueryAggregation | null;
  timeGrain?: TimeGrain | null;
  /** Measures only: percent of total, running total, rank, … (omitted when none). */
  modifier?: MeasureModifier | null;
}

export type Wells = Record<WellId, WellItem[]>;

export interface NumberFormatOptions {
  style: NumberStyle;
  decimals: number | null;
  currency: string;
}

export interface VisualOptionsV1 {
  v: 1;
  wells: Wells;
  title: { show: boolean; text: string | null };
  legend: { show: boolean; position: LegendPosition };
  dataLabels: boolean;
  numberFormat: NumberFormatOptions;
  seriesColors: Record<string, number>;
  axis: { xTitle: string | null; yTitle: string | null; gridLines: boolean };
  smooth: boolean;
}

export type VisualOptions = VisualOptionsV1;

export interface WellSpec {
  id: WellId;
  label: string;
  kind: WellKind;
  /** Most items the well takes. */
  max: number;
  /** Items needed before the visual can render. */
  min: number;
  hint: string;
}

const AXIS: WellSpec = { id: 'category', label: 'Axis', kind: 'dimension', max: 1, min: 0, hint: 'A dimension for the axis' };
const LEGEND: WellSpec = { id: 'series', label: 'Legend', kind: 'dimension', max: 1, min: 0, hint: 'Split values into series' };
const VALUES: WellSpec = { id: 'values', label: 'Values', kind: 'measure', max: 10, min: 1, hint: 'One or more measures' };

/** The wells each visual offers, in display order. */
export const WELL_SPECS: Record<VisualType, readonly WellSpec[]> = {
  TABLE: [
    { id: 'category', label: 'Rows', kind: 'dimension', max: 20, min: 0, hint: 'Group rows by these fields' },
    { id: 'values', label: 'Values', kind: 'measure', max: 20, min: 0, hint: 'Totals per row' },
  ],
  BAR: [AXIS, LEGEND, VALUES],
  COLUMN: [AXIS, LEGEND, VALUES],
  STACKED_BAR: [AXIS, LEGEND, VALUES],
  LINE: [AXIS, LEGEND, VALUES],
  AREA: [AXIS, LEGEND, VALUES],
  PIE: [
    { id: 'category', label: 'Category', kind: 'dimension', max: 1, min: 1, hint: 'One slice per value' },
    { id: 'values', label: 'Values', kind: 'measure', max: 1, min: 1, hint: 'Slice size' },
  ],
  DONUT: [
    { id: 'category', label: 'Category', kind: 'dimension', max: 1, min: 1, hint: 'One slice per value' },
    { id: 'values', label: 'Values', kind: 'measure', max: 1, min: 1, hint: 'Slice size' },
  ],
  KPI: [{ id: 'values', label: 'Value', kind: 'measure', max: 1, min: 1, hint: 'The number to show' }],
  SCATTER: [
    { id: 'category', label: 'Details', kind: 'dimension', max: 1, min: 1, hint: 'One point per value' },
    LEGEND,
    { id: 'values', label: 'X and Y', kind: 'measure', max: 2, min: 2, hint: 'First is X, second is Y' },
  ],
  COMBO: [
    { ...AXIS, min: 1 },
    { id: 'values', label: 'Column values', kind: 'measure', max: 5, min: 0, hint: 'Drawn as columns' },
    { id: 'lineValues', label: 'Line values', kind: 'measure', max: 5, min: 0, hint: 'Drawn as lines (right axis)' },
  ],
};

export const VISUAL_LABELS: Record<VisualType, string> = {
  TABLE: 'Table',
  BAR: 'Bar',
  COLUMN: 'Column',
  LINE: 'Line',
  AREA: 'Area',
  PIE: 'Pie',
  DONUT: 'Donut',
  KPI: 'KPI card',
  STACKED_BAR: 'Stacked bar',
  SCATTER: 'Scatter',
  COMBO: 'Column and line',
};

export function emptyWells(): Wells {
  return { category: [], series: [], values: [], lineValues: [] };
}

export function defaultOptions(): VisualOptionsV1 {
  return {
    v: 1,
    wells: emptyWells(),
    title: { show: true, text: null },
    legend: { show: true, position: 'bottom' },
    dataLabels: false,
    numberFormat: { style: 'auto', decimals: null, currency: 'USD' },
    seriesColors: {},
    axis: { xTitle: null, yTitle: null, gridLines: true },
    smooth: false,
  };
}

type Loose = Record<string, unknown>;

function obj(value: unknown): Loose {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Loose) : {};
}

function str(value: unknown, fallback: string | null): string | null {
  return typeof value === 'string' ? value : fallback;
}

function bool(value: unknown, fallback: boolean): boolean {
  return typeof value === 'boolean' ? value : fallback;
}

function oneOf<T extends string>(value: unknown, allowed: readonly T[], fallback: T): T {
  return allowed.includes(value as T) ? (value as T) : fallback;
}

function wellItems(value: unknown): WellItem[] {
  if (!Array.isArray(value)) return [];
  return value
    .map(obj)
    .filter((item) => typeof item['field'] === 'string' || item['field'] === null)
    .map((item) => {
      const modifier = normalizeModifier(item['modifier']);
      return {
        field: (item['field'] as string | null) ?? null,
        aggregation: (str(item['aggregation'], null) as QueryAggregation | null) ?? null,
        timeGrain: (str(item['timeGrain'], null) as TimeGrain | null) ?? null,
        ...(modifier ? { modifier } : {}),
      };
    });
}

/**
 * Any stored options (any version, partial, or not an object at all) as complete current-version options.
 * Unknown keys are dropped; invalid values fall back to defaults.
 */
export function normalizeOptions(raw: unknown): VisualOptions {
  const source = obj(raw);
  const d = defaultOptions();
  const wells = obj(source['wells']);
  const title = obj(source['title']);
  const legend = obj(source['legend']);
  const numberFormat = obj(source['numberFormat']);
  const axis = obj(source['axis']);
  const decimals = numberFormat['decimals'];
  const colors = obj(source['seriesColors']);
  return {
    v: 1,
    wells: {
      category: wellItems(wells['category']),
      series: wellItems(wells['series']),
      values: wellItems(wells['values']),
      lineValues: wellItems(wells['lineValues']),
    },
    title: { show: bool(title['show'], d.title.show), text: str(title['text'], null) },
    legend: { show: bool(legend['show'], d.legend.show), position: oneOf(legend['position'], ['top', 'bottom', 'right'], 'bottom') },
    dataLabels: bool(source['dataLabels'], d.dataLabels),
    numberFormat: {
      style: oneOf(numberFormat['style'], ['auto', 'number', 'compact', 'percent', 'currency'], 'auto'),
      decimals: typeof decimals === 'number' && decimals >= 0 && decimals <= 6 ? Math.round(decimals) : null,
      currency: typeof numberFormat['currency'] === 'string' && /^[A-Z]{3}$/.test(numberFormat['currency']) ? numberFormat['currency'] : 'USD',
    },
    seriesColors: Object.fromEntries(
      Object.entries(colors).filter(([, v]) => typeof v === 'number' && Number.isInteger(v) && v >= 0 && v < 8),
    ) as Record<string, number>,
    axis: { xTitle: str(axis['xTitle'], null), yTitle: str(axis['yTitle'], null), gridLines: bool(axis['gridLines'], true) },
    smooth: bool(source['smooth'], false),
  };
}

/** Moves wells between visual types: items of wells the new type lacks go to the closest one; caps by max. */
export function adaptWells(wells: Wells, type: VisualType): Wells {
  const specs = WELL_SPECS[type];
  const has = (id: WellId) => specs.some((s) => s.id === id);
  const next = emptyWells();
  const dims = [...wells.category, ...(has('series') ? [] : wells.series)];
  const measures = [...wells.values, ...(has('lineValues') ? [] : wells.lineValues)];
  if (has('category')) next.category = dims;
  if (has('series')) next.series = [...wells.series];
  if (has('values')) next.values = measures;
  if (has('lineValues')) next.lineValues = [...wells.lineValues];
  for (const spec of specs) {
    next[spec.id] = next[spec.id].slice(0, spec.max);
  }
  // With a legend, multi-value charts keep one value (one measure split by series).
  if (has('series') && next.series.length && type !== 'SCATTER') {
    next.values = next.values.slice(0, 1);
  }
  return next;
}

/** What is missing before the visual can render, or null when it is complete. */
export function missingWells(type: VisualType, wells: Wells): string | null {
  for (const spec of WELL_SPECS[type]) {
    const count = wells[spec.id].length;
    if (count < spec.min) {
      return spec.min === 1 ? `Add a field to ${spec.label}` : `Add ${spec.min} fields to ${spec.label}`;
    }
  }
  if (type === 'COMBO' && !wells.values.length && !wells.lineValues.length) {
    return 'Add a field to Column values or Line values';
  }
  if (type === 'TABLE' && !wells.category.length && !wells.values.length) {
    return 'Add fields to Rows or Values';
  }
  return null;
}
