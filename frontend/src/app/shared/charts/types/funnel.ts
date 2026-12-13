// FUNNEL: one stage per category value, largest first (or in the query's order with funnel.sort 'none'), each
// labelled with its conversion from the previous stage. Repeated categories are summed; at most MAX_STAGES stages.

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { categoryLabel, escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import { seriesColor } from '../chart-options';
import type { PointValue } from '../chart-points';
import { formatNumber, toNumber } from '../value-format';
import { funnelSettings } from '../visual-settings';
import { VisualOptions } from '../visual-options';

export const MAX_STAGES = 20;

export interface FunnelStage {
  name: string;
  value: number;
  raw: CellValue;
  /** This stage as a share of the previous one (null for the first stage or after an empty stage). */
  ofPrevious: number | null;
  /** This stage as a share of the first one (null when the first is empty). */
  ofFirst: number | null;
}

/** The stages in drawing order, with their conversion rates. */
export function funnelStages(result: Pick<QueryResult, 'columns' | 'rows'>, options: VisualOptions, wells: ResolvedWells): FunnelStage[] {
  const catIndex = wells.category[0] ?? -1;
  const valueIndex = wells.values[0] ?? -1;
  if (valueIndex < 0) return [];
  const catCol = catIndex >= 0 ? result.columns[catIndex] : null;
  const byName = new Map<string, { name: string; value: number; raw: CellValue }>();
  for (const row of result.rows) {
    const raw = catIndex >= 0 ? row[catIndex] : '';
    const name = categoryLabel(raw, catCol);
    const slot = byName.get(name) ?? { name, value: 0, raw };
    slot.value += toNumber(row[valueIndex]) ?? 0;
    byName.set(name, slot);
  }
  let stages = [...byName.values()];
  if (funnelSettings(options).sort === 'descending') stages = stages.sort((a, b) => b.value - a.value);
  stages = stages.slice(0, MAX_STAGES);
  const first = stages[0]?.value ?? 0;
  return stages.map((s, i) => {
    const previous = i > 0 ? stages[i - 1].value : 0;
    return { ...s, ofPrevious: i > 0 && previous !== 0 ? s.value / previous : null, ofFirst: first !== 0 ? s.value / first : null };
  });
}

function percent(share: number): string {
  return `${(share * 100).toFixed(share < 0.1 ? 1 : 0)}%`;
}

export function funnelOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const valueCol = wells.values[0] !== undefined ? result.columns[wells.values[0]] : undefined;
  const stages = funnelStages(result, options, wells);
  const fmt = (v: number) => formatNumber(v, options.numberFormat, valueCol?.format);
  const max = Math.max(0, ...stages.map((s) => s.value));
  const data = stages.map((s, i) => {
    const color = seriesColor(s.name, i, options, palette);
    return { name: s.name, value: s.value, ...(color ? { itemStyle: { color } } : {}) };
  });
  return {
    animationDuration: 300,
    legend: { show: false },
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (p: { dataIndex: number }) => {
        const s = stages[p.dataIndex];
        if (!s) return '';
        const lines = [`<strong>${escapeHtml(s.name)}</strong>: ${escapeHtml(fmt(s.value))}`];
        if (s.ofPrevious !== null) lines.push(`${percent(s.ofPrevious)} of the previous stage`);
        if (s.ofFirst !== null && p.dataIndex > 0) lines.push(`${percent(s.ofFirst)} of the first stage`);
        return lines.join('<br>');
      },
    },
    series: [
      {
        type: 'funnel',
        name: valueCol?.label ?? '',
        sort: 'none',
        min: 0,
        max: max || 1,
        left: '6%',
        right: '34%',
        top: 12,
        bottom: 12,
        gap: 2,
        minSize: '8%',
        data,
        label: {
          show: true,
          position: 'right',
          fontSize: 11,
          formatter: (p: { dataIndex: number }) => {
            const s = stages[p.dataIndex];
            if (!s) return '';
            const value = options.dataLabels ? `: ${fmt(s.value)}` : '';
            return s.ofPrevious === null ? `${s.name}${value}` : `${s.name}${value} (${percent(s.ofPrevious)})`;
          },
        },
        labelLine: { show: true, length: 12 },
        itemStyle: { borderWidth: 0 },
        emphasis: { label: { fontWeight: 600 } },
      },
    ],
  } as unknown as EChartsOption;
}

/** The point of each stage (its category value). */
export function funnelPointValues(input: ChartInput, wells: ResolvedWells): (PointValue[] | null)[][] {
  const catIndex = wells.category[0];
  if (catIndex === undefined) return [[]];
  const column = input.result.columns[catIndex];
  return [funnelStages(input.result, input.options, wells).map((s) => [{ column, value: s.raw }])];
}
