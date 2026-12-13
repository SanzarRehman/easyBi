// GAUGE: one value on a dial from a minimum to a maximum, with an optional target marker and colour bands
// (options.gauge, see visual-settings.ts). The value is the first measure's first row; the second and third measures
// are the target and maximum (which is second follows gauge.secondMeasure); fixed numbers in the settings win.

import type { EChartsOption } from 'echarts';
import { QueryResult, ResultColumn } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import { niceDown, niceUp } from '../nice-number';
import { formatAxisNumber, formatNumber, toNumber } from '../value-format';
import { VisualOptions } from '../visual-options';
import { gaugeSettings } from '../visual-settings';

export interface GaugeModel {
  label: string;
  column: ResultColumn;
  value: number | null;
  target: number | null;
  min: number;
  max: number;
  /** Colour stops for the dial: [fraction of the range (0–1), colour]. Empty without bands. */
  stops: [number, string][];
}

/** The gauge's numbers: value, target and range, from the measures and the settings. Null without a measure. */
export function gaugeModel(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions, wells: ResolvedWells): GaugeModel | null {
  const [valueIndex, second, third] = wells.values;
  if (valueIndex === undefined) return null;
  const settings = gaugeSettings(options);
  const row = result.rows[0] ?? [];
  const read = (i: number | undefined) => (i === undefined || result.columns[i]?.masked ? null : toNumber(row[i]));
  const [targetIndex, maxIndex] = settings.secondMeasure === 'max' ? [third, second] : [second, third];
  const column = result.columns[valueIndex];
  const value = column.masked ? null : toNumber(row[valueIndex]);
  const target = settings.target ?? read(targetIndex);
  const top = Math.max(value ?? 0, target ?? 0);
  let min = settings.min ?? (value !== null && value < 0 ? niceDown(value * 1.1) : 0);
  let max = settings.max ?? read(maxIndex) ?? (top > min ? niceUp(min + (top - min) * 1.1) : min + 1);
  if (max <= min) [min, max] = [min, min + Math.max(1, Math.abs(min))];
  const span = max - min;
  const stops: [number, string][] = settings.bands.map((b) => [Math.min(1, Math.max(0, (b.to - min) / span)), b.color]);
  if (stops.length && stops[stops.length - 1][0] < 1) stops.push([1, TRACK]);
  return { label: column.label, column, value, target, min, max, stops };
}

/** The empty part of the dial: a neutral grey that reads on light and dark surfaces. */
const TRACK = 'rgba(127, 127, 127, 0.18)';
const START = 210;
const END = -30;

export function gaugeOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const model = gaugeModel(result, options, wells);
  if (!model) return {};
  const fmt = (v: number | null) => formatNumber(v, options.numberFormat, model.column.format);
  const accent = palette[0] ?? '#6d4aff';
  const banded = model.stops.length > 0;
  const shared = { type: 'gauge', min: model.min, max: model.max, startAngle: START, endAngle: END, radius: '88%', center: ['50%', '58%'] };
  const series: Record<string, unknown>[] = [
    {
      ...shared,
      name: model.label,
      splitNumber: 4,
      progress: { show: !banded, width: 14, roundCap: true, itemStyle: { color: accent } },
      axisLine: { roundCap: !banded, lineStyle: { width: 14, color: banded ? model.stops : [[1, TRACK]] } },
      pointer: { show: banded, length: '62%', width: 5, itemStyle: { color: accent } },
      anchor: { show: banded, size: 10, itemStyle: { color: accent } },
      axisTick: { show: false },
      splitLine: { show: false },
      axisLabel: { distance: 20, fontSize: 10, formatter: (v: number) => formatAxisNumber(v, options.numberFormat, model.column.format) },
      title: { show: true, offsetCenter: [0, '78%'], fontSize: 12 },
      detail: { valueAnimation: true, offsetCenter: [0, banded ? '42%' : '8%'], fontSize: 26, fontWeight: 600, formatter: (v: number) => fmt(toNumber(v)) },
      data: [{ value: model.value ?? 0, name: model.label }],
    },
  ];
  if (model.target !== null) {
    series.push({
      ...shared,
      name: 'Target',
      silent: true,
      axisLine: { show: false },
      axisTick: { show: false },
      splitLine: { show: false },
      axisLabel: { show: false },
      progress: { show: false },
      pointer: { icon: 'rect', length: '16%', width: 4, offsetCenter: [0, '-74%'], itemStyle: { color: palette[3] ?? '#f0a202' } },
      anchor: { show: false },
      title: { show: false },
      detail: { show: false },
      data: [{ value: Math.min(model.max, Math.max(model.min, model.target)), name: 'Target' }],
    });
  }
  return {
    animationDuration: 300,
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: () =>
        `<strong>${escapeHtml(model.label)}</strong>: ${escapeHtml(fmt(model.value))}` +
        (model.target !== null ? `<br>Target: ${escapeHtml(fmt(model.target))}` : '') +
        `<br>Range: ${escapeHtml(fmt(model.min))} – ${escapeHtml(fmt(model.max))}`,
    },
    series,
  } as unknown as EChartsOption;
}
