// HEATMAP: a grid of the X axis values (Axis well) by the Y axis values (Legend well, labelled "Y axis"), each cell
// coloured by one measure on the theme's sequential scale (visualMap). Repeated cells are summed; empty and masked
// values leave the cell blank.

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { categoryLabel, escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import type { PointValue } from '../chart-points';
import { formatAxisNumber, formatNumber, toNumber } from '../value-format';

export interface HeatmapCell {
  x: number;
  y: number;
  value: number;
}

export interface HeatmapGrid {
  xColumn: ResultColumn | null;
  yColumn: ResultColumn | null;
  valueColumn: ResultColumn | null;
  xs: CellValue[];
  ys: CellValue[];
  cells: HeatmapCell[];
  min: number;
  max: number;
}

function keyOf(value: CellValue): string {
  return value === null ? '\u0000null' : String(value);
}

/** The axis values (first-seen order) and one summed cell per (x, y) pair with a number. */
export function heatmapGrid(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): HeatmapGrid {
  const cols = result.columns;
  const xi = wells.category[0];
  const yi = wells.series[0];
  const vi = wells.values[0];
  const grid: HeatmapGrid = {
    xColumn: xi !== undefined ? cols[xi] : null,
    yColumn: yi !== undefined ? cols[yi] : null,
    valueColumn: vi !== undefined ? cols[vi] : null,
    xs: [],
    ys: [],
    cells: [],
    min: 0,
    max: 0,
  };
  if (vi === undefined || cols[vi].masked) return grid;
  const xPos = new Map<string, number>();
  const yPos = new Map<string, number>();
  const cellPos = new Map<string, number>();
  const position = (map: Map<string, number>, list: CellValue[], value: CellValue) => {
    const key = keyOf(value);
    let pos = map.get(key);
    if (pos === undefined) {
      pos = list.push(value) - 1;
      map.set(key, pos);
    }
    return pos;
  };
  for (const row of result.rows) {
    const x = position(xPos, grid.xs, xi !== undefined ? row[xi] : '');
    const y = position(yPos, grid.ys, yi !== undefined ? row[yi] : '');
    const value = toNumber(row[vi]);
    if (value === null) continue;
    const key = `${x}|${y}`;
    const at = cellPos.get(key);
    if (at === undefined) cellPos.set(key, grid.cells.push({ x, y, value }) - 1);
    else grid.cells[at].value += value;
  }
  if (grid.cells.length) {
    grid.min = Math.min(...grid.cells.map((c) => c.value));
    grid.max = Math.max(...grid.cells.map((c) => c.value));
  }
  return grid;
}

export function heatmapOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, result } = input;
  const grid = heatmapGrid(result, wells);
  const fmt = (v: unknown) => formatNumber(toNumber(v as CellValue), options.numberFormat, grid.valueColumn?.format);
  const xLabels = grid.xs.map((v) => categoryLabel(v, grid.xColumn));
  const yLabels = grid.ys.map((v) => categoryLabel(v, grid.yColumn));
  const max = grid.max === grid.min ? grid.min + 1 : grid.max;
  return {
    animationDuration: 300,
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (p: { value: [number, number, number] }) => {
        const [x, y, v] = p.value;
        return `<strong>${escapeHtml(xLabels[x] ?? '')} · ${escapeHtml(yLabels[y] ?? '')}</strong>: ${escapeHtml(fmt(v))}`;
      },
    },
    grid: { containLabel: true, left: 8, right: 16, top: 12, bottom: 48 },
    xAxis: {
      type: 'category',
      data: xLabels,
      name: options.axis.xTitle ?? undefined,
      nameLocation: 'middle',
      nameGap: 28,
      splitArea: { show: false },
      axisLabel: { hideOverlap: true, width: 100, overflow: 'truncate' },
    },
    yAxis: {
      type: 'category',
      data: yLabels,
      name: options.axis.yTitle ?? undefined,
      nameLocation: 'middle',
      nameGap: 80,
      splitArea: { show: false },
      axisLabel: { width: 120, overflow: 'truncate' },
    },
    visualMap: {
      type: 'continuous',
      min: grid.min,
      max,
      calculable: true,
      orient: 'horizontal',
      left: 'center',
      bottom: 0,
      itemWidth: 10,
      itemHeight: 140,
      formatter: (v: number) => formatAxisNumber(v, options.numberFormat, grid.valueColumn?.format),
    },
    series: [
      {
        type: 'heatmap',
        name: grid.valueColumn?.label ?? '',
        data: grid.cells.map((c) => [c.x, c.y, c.value]),
        label: { show: options.dataLabels, fontSize: 10, formatter: (p: { value: [number, number, number] }) => fmt(p.value[2]) },
        itemStyle: { borderWidth: 1, borderColor: 'rgba(127, 127, 127, 0.15)' },
        emphasis: { itemStyle: { borderColor: 'rgba(127, 127, 127, 0.8)', borderWidth: 1 } },
      },
    ],
  } as unknown as EChartsOption;
}

/** One point per cell: its X and Y values. */
export function heatmapPointValues(input: ChartInput, wells: ResolvedWells): (PointValue[] | null)[][] {
  const grid = heatmapGrid(input.result, wells);
  return [
    grid.cells.map((c) => {
      const values: PointValue[] = [];
      if (grid.xColumn) values.push({ column: grid.xColumn, value: grid.xs[c.x] });
      if (grid.yColumn) values.push({ column: grid.yColumn, value: grid.ys[c.y] });
      return values;
    }),
  ];
}
