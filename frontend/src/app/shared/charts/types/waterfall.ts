// WATERFALL: each step's change floats from the running total before it to the one after it (increases and
// decreases in their own colours), with an optional total bar. Steps follow the query's order (dates by period).
// Drawn as one stack with stackStrategy 'all': an invisible base bar, then the increase, decrease and total bars, so
// steps that cross zero are drawn right. Series order: base, increase, decrease, total.

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { isoDate } from '../../query/drill';
import { categoryLabel, escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import type { PointValue } from '../chart-points';
import { formatAxisNumber, formatNumber, toNumber } from '../value-format';
import { waterfallSettings } from '../visual-settings';

export const TOTAL_LABEL = 'Total';
const STACK = 'waterfall';

export interface WaterfallStep {
  name: string;
  raw: CellValue;
  value: number;
  start: number;
  end: number;
}

export interface WaterfallModel {
  steps: WaterfallStep[];
  total: number;
  categoryColumn: ResultColumn | null;
  valueColumn: ResultColumn | null;
}

/** The steps with their running totals (repeated categories summed; time-grained dates in date order). */
export function waterfallModel(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): WaterfallModel {
  const cols = result.columns;
  const ci = wells.category[0];
  const vi = wells.values[0];
  const categoryColumn = ci !== undefined ? cols[ci] : null;
  const valueColumn = vi !== undefined ? cols[vi] : null;
  if (vi === undefined) return { steps: [], total: 0, categoryColumn, valueColumn };
  const byKey = new Map<string, { raw: CellValue; value: number }>();
  for (const row of result.rows) {
    const raw = ci !== undefined ? row[ci] : '';
    const key = raw === null ? '\u0000null' : String(raw);
    const slot = byKey.get(key) ?? { raw, value: 0 };
    slot.value += toNumber(row[vi]) ?? 0;
    byKey.set(key, slot);
  }
  let entries = [...byKey.values()];
  if (categoryColumn?.timeGrain && !categoryColumn.masked && entries.every((e) => isoDate(e.raw))) {
    entries = entries.sort((a, b) => String(a.raw).localeCompare(String(b.raw)));
  }
  let running = 0;
  const steps = entries.map((e) => {
    const start = running;
    running += e.value;
    return { name: categoryLabel(e.raw, categoryColumn), raw: e.raw, value: e.value, start, end: running };
  });
  return { steps, total: running, categoryColumn, valueColumn };
}

export function waterfallColors(input: Pick<ChartInput, 'options' | 'palette'>): { increase: string; decrease: string; total: string } {
  const s = waterfallSettings(input.options);
  return {
    increase: s.increase ?? input.palette[5] ?? '#3f9a2c',
    decrease: s.decrease ?? input.palette[7] ?? '#e5484d',
    total: s.totalColor ?? input.palette[0] ?? '#6d4aff',
  };
}

interface AxisParam {
  dataIndex?: number;
}

export function waterfallOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, result } = input;
  const model = waterfallModel(result, wells);
  const showTotal = waterfallSettings(options).total;
  const colors = waterfallColors(input);
  const fmt = (v: number) => formatNumber(v, options.numberFormat, model.valueColumn?.format);
  const signed = (v: number) => (v > 0 ? `+${fmt(v)}` : fmt(v));
  const steps = model.steps;
  const names = [...steps.map((s) => s.name), ...(showTotal ? [TOTAL_LABEL] : [])];
  const pad = (values: (number | null)[], total: number | null) => (showTotal ? [...values, total] : values);
  const label = (formatter: (i: number) => string) => ({
    show: options.dataLabels,
    position: 'top',
    fontSize: 11,
    formatter: (p: { dataIndex: number }) => formatter(p.dataIndex),
  });
  const bar = { type: 'bar', stack: STACK, stackStrategy: 'all', barMaxWidth: 48 };
  const series = [
    {
      ...bar,
      name: 'Base',
      data: pad(
        steps.map((s) => Math.min(s.start, s.end)),
        0,
      ),
      itemStyle: { color: 'transparent', borderColor: 'transparent' },
      emphasis: { disabled: true },
      silent: true,
      tooltip: { show: false },
    },
    {
      ...bar,
      name: 'Increase',
      data: pad(
        steps.map((s) => (s.value >= 0 ? s.value : null)),
        null,
      ),
      itemStyle: { color: colors.increase },
      label: label((i) => (steps[i] ? signed(steps[i].value) : '')),
    },
    {
      ...bar,
      name: 'Decrease',
      data: pad(
        steps.map((s) => (s.value < 0 ? -s.value : null)),
        null,
      ),
      itemStyle: { color: colors.decrease },
      label: label((i) => (steps[i] ? signed(steps[i].value) : '')),
    },
    ...(showTotal
      ? [
          {
            ...bar,
            name: TOTAL_LABEL,
            data: [...steps.map(() => null), model.total],
            itemStyle: { color: colors.total },
            label: label(() => fmt(model.total)),
          },
        ]
      : []),
  ];
  return {
    animationDuration: 300,
    legend: { show: options.legend.show, type: 'scroll', bottom: 0, data: ['Increase', 'Decrease', ...(showTotal ? [TOTAL_LABEL] : [])] },
    grid: { containLabel: true, left: 8, right: 16, top: 16, bottom: options.legend.show ? 36 : 8 },
    tooltip: {
      trigger: 'axis',
      confine: true,
      axisPointer: { type: 'shadow' },
      formatter: (raw: unknown) => {
        const i = ((Array.isArray(raw) ? raw[0] : raw) as AxisParam)?.dataIndex ?? -1;
        const s = steps[i];
        if (!s) return i === steps.length && showTotal ? `<strong>${TOTAL_LABEL}</strong>: ${escapeHtml(fmt(model.total))}` : '';
        return `<strong>${escapeHtml(s.name)}</strong><br>Change: <strong>${escapeHtml(signed(s.value))}</strong><br>Running total: ${escapeHtml(fmt(s.end))}`;
      },
    },
    xAxis: {
      type: 'category',
      data: names,
      name: options.axis.xTitle ?? undefined,
      nameLocation: 'middle',
      nameGap: 28,
      axisLabel: { hideOverlap: true, width: 100, overflow: 'truncate' },
    },
    yAxis: {
      type: 'value',
      name: options.axis.yTitle ?? undefined,
      nameLocation: 'middle',
      nameGap: 48,
      splitLine: { show: options.axis.gridLines },
      axisLabel: { formatter: (v: number) => formatAxisNumber(v, options.numberFormat, model.valueColumn?.format) },
    },
    series,
  } as unknown as EChartsOption;
}

/** Points by series: the base and total bars have none; increase and decrease bars stand for their step. */
export function waterfallPointValues(input: ChartInput, wells: ResolvedWells): (PointValue[] | null)[][] {
  const model = waterfallModel(input.result, wells);
  const showTotal = waterfallSettings(input.options).total;
  const none = () => [...model.steps.map(() => null), ...(showTotal ? [null] : [])];
  const col = model.categoryColumn;
  const steps = [...model.steps.map((s) => (col ? [{ column: col, value: s.raw }] : null)), ...(showTotal ? [null] : [])];
  return [none(), steps, steps, ...(showTotal ? [none()] : [])];
}
