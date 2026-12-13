// Settings of the GAUGE, FUNNEL, WATERFALL and MAP visuals, stored as optional groups of `visual.options` (no
// version bump: absent = defaults). Pure: normalising stored shapes and reading them with defaults.
//
//   gauge:     { min: number | null,            // null = 0 (or below a negative value)
//                max: number | null,            // fixed maximum; null = from a measure, else a round number above
//                target: number | null,         // fixed target; null = from a measure, else none
//                secondMeasure: 'target' | 'max', // what the second measure of the Values well is (the third is the other)
//                bands: [{ to: number, color: '#rrggbb' }] }  // colour bands up to each value, at most 6, ascending
//   funnel:    { sort: 'descending' | 'none' }   // none = the query's order (an ordered pipeline)
//   waterfall: { total: boolean,                 // a total bar at the end (default true)
//                increase / decrease / totalColor: '#rrggbb' | null }  // null = the theme's green / red / violet
//   map:       { kind: 'auto' | 'filled' | 'points' }  // auto = points when two number fields look like latitude
//                                                       // and longitude, else countries filled by value

import { hexColor } from './conditional-format';

export const MAX_GAUGE_BANDS = 6;

export interface GaugeBand {
  to: number;
  color: string;
}

export interface GaugeSettings {
  min: number | null;
  max: number | null;
  target: number | null;
  secondMeasure: 'target' | 'max';
  bands: GaugeBand[];
}

export interface FunnelSettings {
  sort: 'descending' | 'none';
}

export interface WaterfallSettings {
  total: boolean;
  increase: string | null;
  decrease: string | null;
  totalColor: string | null;
}

export type MapKind = 'auto' | 'filled' | 'points';

export interface MapSettings {
  kind: MapKind;
}

export interface VisualTypeSettings {
  gauge?: GaugeSettings;
  funnel?: FunnelSettings;
  waterfall?: WaterfallSettings;
  map?: MapSettings;
}

type Loose = Record<string, unknown>;

function obj(value: unknown): Loose {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Loose) : {};
}

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

export function gaugeSettings(options: Pick<VisualTypeSettings, 'gauge'>): GaugeSettings {
  return { min: null, max: null, target: null, secondMeasure: 'target', bands: [], ...(options.gauge ?? {}) };
}

export function funnelSettings(options: Pick<VisualTypeSettings, 'funnel'>): FunnelSettings {
  return { sort: 'descending', ...(options.funnel ?? {}) };
}

export function waterfallSettings(options: Pick<VisualTypeSettings, 'waterfall'>): WaterfallSettings {
  return { total: true, increase: null, decrease: null, totalColor: null, ...(options.waterfall ?? {}) };
}

export function mapSettings(options: Pick<VisualTypeSettings, 'map'>): MapSettings {
  return { kind: 'auto', ...(options.map ?? {}) };
}

function gauge(raw: unknown): GaugeSettings {
  const g = obj(raw);
  const bands = (Array.isArray(g['bands']) ? g['bands'] : [])
    .map(obj)
    .map((b) => ({ to: num(b['to']), color: hexColor(b['color']) }))
    .filter((b): b is GaugeBand => b.to !== null && b.color !== null)
    .sort((a, b) => a.to - b.to)
    .slice(0, MAX_GAUGE_BANDS);
  return {
    min: num(g['min']),
    max: num(g['max']),
    target: num(g['target']),
    secondMeasure: g['secondMeasure'] === 'max' ? 'max' : 'target',
    bands,
  };
}

/** The type settings the stored options have (only those present), normalised. */
export function normalizeTypeSettings(source: Loose): VisualTypeSettings {
  const out: VisualTypeSettings = {};
  if (source['gauge'] !== undefined) out.gauge = gauge(source['gauge']);
  if (source['funnel'] !== undefined) out.funnel = { sort: obj(source['funnel'])['sort'] === 'none' ? 'none' : 'descending' };
  if (source['waterfall'] !== undefined) {
    const w = obj(source['waterfall']);
    out.waterfall = {
      total: typeof w['total'] === 'boolean' ? w['total'] : true,
      increase: hexColor(w['increase']),
      decrease: hexColor(w['decrease']),
      totalColor: hexColor(w['totalColor']),
    };
  }
  if (source['map'] !== undefined) {
    const kind = obj(source['map'])['kind'];
    out.map = { kind: kind === 'filled' || kind === 'points' ? kind : 'auto' };
  }
  return out;
}
