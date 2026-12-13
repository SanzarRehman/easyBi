// MAP: (a) a filled world map, countries coloured by one measure (visualMap, the theme's sequential scale), the
// location given as an English country name or an ISO-2 / ISO-3 code; (b) a point map, one bubble per latitude /
// longitude pair sized by the measure, over the same outlines. options.map.kind picks one; 'auto' draws points when
// two number fields look like latitude and longitude. Locations that cannot be placed are listed in a note.
// Needs the world map loaded (`input.geo`, world-map.ts); without it the option is empty.

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { categoryLabel, escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import type { PointValue } from '../chart-points';
import { formatAxisNumber, formatNumber, toNumber } from '../value-format';
import { mapSettings } from '../visual-settings';
import { VisualOptions } from '../visual-options';
import { CountryIndex, WORLD_MAP, matchCountry } from './world-map';

export const MIN_BUBBLE = 6;
export const MAX_BUBBLE = 28;
/** Region and land colours that read on light and dark surfaces. */
const LAND = 'rgba(127, 127, 127, 0.14)';
const BORDER = 'rgba(127, 127, 127, 0.5)';

export interface MapLayout {
  mode: 'filled' | 'points';
  location: number | null;
  latitude: number | null;
  longitude: number | null;
  label: number | null;
  value: number | null;
}

function numeric(column: ResultColumn): boolean {
  return column.dataType === 'NUMBER' && !column.masked;
}

/** Which result columns are the location (or latitude / longitude and label) and the measure. */
export function mapLayout(result: Pick<QueryResult, 'columns'>, options: VisualOptions, wells: ResolvedWells): MapLayout {
  const cols = result.columns;
  const dims = wells.category;
  const nums = dims.filter((i) => numeric(cols[i]));
  const named = (re: RegExp) => nums.find((i) => re.test(cols[i].name) || re.test(cols[i].label));
  let latitude = named(/lat/i) ?? null;
  let longitude = named(/lon|lng/i) ?? null;
  if (latitude === null || longitude === null || latitude === longitude) {
    [latitude, longitude] = nums.length >= 2 ? [nums[0], nums[1]] : [null, null];
  }
  const kind = mapSettings(options).kind;
  const canPoints = latitude !== null && longitude !== null;
  const mode = kind === 'points' || (kind === 'auto' && canPoints) ? 'points' : 'filled';
  const value = wells.values[0] ?? null;
  if (mode === 'points') {
    const label = dims.find((i) => i !== latitude && i !== longitude) ?? null;
    return { mode, location: null, latitude, longitude, label, value };
  }
  const location = dims.find((i) => !numeric(cols[i])) ?? dims[0] ?? null;
  return { mode, location, latitude: null, longitude: null, label: null, value };
}

export interface MapRegion {
  name: string;
  value: number | null;
  /** The location values that matched this region (two spellings of one country both filter). */
  raws: CellValue[];
}

/** Countries with their summed values, and the location labels that matched none. */
export function filledRegions(result: Pick<QueryResult, 'columns' | 'rows'>, layout: MapLayout, geo: CountryIndex): { regions: MapRegion[]; unmatched: string[] } {
  const regions = new Map<string, MapRegion>();
  const unmatched = new Set<string>();
  if (layout.location === null) return { regions: [], unmatched: [] };
  const locCol = result.columns[layout.location];
  for (const row of result.rows) {
    const raw = row[layout.location];
    const name = locCol.masked ? null : matchCountry(raw, geo);
    if (!name) {
      if (raw !== null && raw !== undefined && raw !== '') unmatched.add(categoryLabel(raw, locCol));
      continue;
    }
    const region = regions.get(name) ?? { name, value: null, raws: [] };
    const v = layout.value === null ? null : toNumber(row[layout.value]);
    if (v !== null) region.value = (region.value ?? 0) + v;
    if (!region.raws.some((r) => String(r) === String(raw))) region.raws.push(raw);
    regions.set(name, region);
  }
  return { regions: [...regions.values()], unmatched: [...unmatched] };
}

export interface MapPoint {
  longitude: number;
  latitude: number;
  value: number | null;
  label: string;
  row: number;
}

/** The rows with a valid latitude and longitude, and how many had none. */
export function mapPoints(result: Pick<QueryResult, 'columns' | 'rows'>, layout: MapLayout): { points: MapPoint[]; invalid: number } {
  const points: MapPoint[] = [];
  let invalid = 0;
  if (layout.latitude === null || layout.longitude === null) return { points, invalid: result.rows.length };
  result.rows.forEach((row, r) => {
    const lat = toNumber(row[layout.latitude!]);
    const lon = toNumber(row[layout.longitude!]);
    if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
      invalid++;
      return;
    }
    const label = layout.label !== null ? categoryLabel(row[layout.label], result.columns[layout.label]) : '';
    points.push({ latitude: lat, longitude: lon, value: layout.value === null ? null : toNumber(row[layout.value]), label, row: r });
  });
  return { points, invalid };
}

/** Bubble size by area: the largest |value| gets MAX_BUBBLE. */
export function bubbleSize(value: number | null, maxAbs: number): number {
  if (value === null || maxAbs <= 0) return MIN_BUBBLE;
  return MIN_BUBBLE + (MAX_BUBBLE - MIN_BUBBLE) * Math.sqrt(Math.abs(value) / maxAbs);
}

function extent(values: (number | null)[]): { min: number; max: number } {
  const known = values.filter((v): v is number => v !== null);
  if (!known.length) return { min: 0, max: 1 };
  const min = Math.min(...known);
  const max = Math.max(...known);
  return { min, max: max === min ? min + 1 : max };
}

export function mapOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  if (!input.geo) return {};
  const layout = mapLayout(result, options, wells);
  const valueCol = layout.value !== null ? result.columns[layout.value] : null;
  const fmt = (v: unknown) => formatNumber(toNumber(v as CellValue), options.numberFormat, valueCol?.format);
  const visualMap = (min: number, max: number) => ({
    type: 'continuous',
    min,
    max,
    calculable: true,
    orient: 'horizontal',
    left: 'center',
    bottom: 0,
    itemWidth: 10,
    itemHeight: 140,
    formatter: (v: number) => formatAxisNumber(v, options.numberFormat, valueCol?.format),
  });
  if (layout.mode === 'filled') {
    const { regions } = filledRegions(result, layout, input.geo);
    const { min, max } = extent(regions.map((r) => r.value));
    return {
      animationDuration: 300,
      tooltip: {
        trigger: 'item',
        confine: true,
        formatter: (p: { name: string; value: unknown }) => `<strong>${escapeHtml(p.name)}</strong>: ${escapeHtml(fmt(p.value))}`,
      },
      ...(valueCol && !valueCol.masked ? { visualMap: visualMap(min, max) } : {}),
      series: [
        {
          type: 'map',
          map: WORLD_MAP,
          name: valueCol?.label ?? '',
          roam: true,
          scaleLimit: { min: 1, max: 12 },
          top: 8,
          bottom: 40,
          selectedMode: false,
          itemStyle: { areaColor: LAND, borderColor: BORDER, borderWidth: 0.5 },
          emphasis: { label: { show: false }, itemStyle: { borderColor: BORDER, borderWidth: 1.5 } },
          label: { show: false },
          data: regions.map((r, i) => ({ name: r.name, value: r.value, pointIndex: i })),
        },
      ],
    } as unknown as EChartsOption;
  }
  const { points } = mapPoints(result, layout);
  const maxAbs = Math.max(0, ...points.map((p) => Math.abs(p.value ?? 0)));
  return {
    animationDuration: 300,
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (p: { dataIndex: number }) => {
        const pt = points[p.dataIndex];
        if (!pt) return '';
        const head = pt.label || `${pt.latitude.toFixed(3)}, ${pt.longitude.toFixed(3)}`;
        return `<strong>${escapeHtml(head)}</strong>${valueCol ? `<br>${escapeHtml(valueCol.label)}: ${escapeHtml(fmt(pt.value))}` : ''}`;
      },
    },
    geo: {
      map: WORLD_MAP,
      roam: true,
      scaleLimit: { min: 1, max: 12 },
      top: 8,
      bottom: 8,
      silent: true,
      itemStyle: { areaColor: LAND, borderColor: BORDER, borderWidth: 0.5 },
    },
    series: [
      {
        type: 'scatter',
        coordinateSystem: 'geo',
        name: valueCol?.label ?? '',
        data: points.map((p, i) => ({ name: p.label, value: [p.longitude, p.latitude, p.value], pointIndex: i, symbolSize: bubbleSize(p.value, maxAbs) })),
        itemStyle: { color: palette[0] ?? '#6d4aff', opacity: 0.75, borderColor: 'rgba(255, 255, 255, 0.7)', borderWidth: 0.5 },
        label: { show: options.dataLabels, position: 'right', fontSize: 10, formatter: (p: { name: string }) => p.name },
        emphasis: { scale: 1.2 },
      },
    ],
  } as unknown as EChartsOption;
}

/** One point per region (its matching location values) or per bubble (latitude, longitude and label). */
export function mapPointValues(input: ChartInput, wells: ResolvedWells): (PointValue[] | null)[][] {
  if (!input.geo) return [];
  const { result } = input;
  const layout = mapLayout(result, input.options, wells);
  if (layout.mode === 'filled') {
    if (layout.location === null) return [];
    const column = result.columns[layout.location];
    return [filledRegions(result, layout, input.geo).regions.map((r) => r.raws.map((value) => ({ column, value })))];
  }
  return [
    mapPoints(result, layout).points.map((p) =>
      [layout.latitude, layout.longitude, layout.label]
        .filter((i): i is number => i !== null)
        .map((i) => ({ column: result.columns[i], value: result.rows[p.row][i] })),
    ),
  ];
}

/** "3 locations not found on the map: Atlantis, …" and friends; "Loading the map…" until it is there. */
export function mapNotes(input: ChartInput, wells: ResolvedWells): string[] {
  if (!input.geo) return [];
  const layout = mapLayout(input.result, input.options, wells);
  if (layout.mode === 'filled') {
    if (layout.location !== null && input.result.columns[layout.location].masked) return ['The location field is masked for you, so no country can be placed.'];
    const { unmatched } = filledRegions(input.result, layout, input.geo);
    if (!unmatched.length) return [];
    const shown = unmatched.slice(0, 3).join(', ') + (unmatched.length > 3 ? ', …' : '');
    return [`${unmatched.length} location${unmatched.length === 1 ? '' : 's'} not found on the map: ${shown}`];
  }
  if (layout.latitude === null || layout.longitude === null) return ['A point map needs latitude and longitude fields (numbers) in Location.'];
  const { invalid } = mapPoints(input.result, layout);
  return invalid ? [`${invalid} row${invalid === 1 ? '' : 's'} without a valid latitude and longitude ${invalid === 1 ? 'is' : 'are'} not shown.`] : [];
}
