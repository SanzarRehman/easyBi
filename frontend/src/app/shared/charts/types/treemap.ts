// TREEMAP: boxes sized by one measure, by one dimension or two nested ones (the second inside the first). Clicking a
// box cross-filters (no zoom). Zero and negative values have no area and are left out (counted in a note).
// Every node carries `pointIndex`, its index in the flat point list, because ECharts numbers tree nodes its own way.

import type { EChartsOption } from 'echarts';
import { CellValue, QueryResult, ResultColumn } from '@core/api/models';
import { ResolvedWells } from '../../query/query-builder';
import { categoryLabel, escapeHtml } from '../chart-labels';
import type { ChartInput } from '../chart-options';
import { seriesColor } from '../chart-options';
import type { PointValue } from '../chart-points';
import { formatNumber, toNumber } from '../value-format';

export interface TreemapNode {
  name: string;
  value: number;
  pointIndex: number;
  children?: TreemapNode[];
}

export interface TreemapTree {
  nodes: TreemapNode[];
  /** The point values of each node, by pointIndex. */
  points: PointValue[][];
  /** Rows left out for a zero, negative or empty value. */
  skipped: number;
  valueColumn: ResultColumn | null;
}

/** The nested nodes (largest first) and their points. */
export function treemapTree(result: Pick<QueryResult, 'columns' | 'rows'>, wells: ResolvedWells): TreemapTree {
  const cols = result.columns;
  const [ai, bi] = wells.category;
  const vi = wells.values[0];
  const empty: TreemapTree = { nodes: [], points: [], skipped: 0, valueColumn: vi !== undefined ? cols[vi] : null };
  if (ai === undefined || vi === undefined) return empty;
  interface Group {
    name: string;
    raw: CellValue;
    value: number;
    children: Map<string, { name: string; raw: CellValue; value: number }>;
  }
  const groups = new Map<string, Group>();
  let skipped = 0;
  for (const row of result.rows) {
    const value = toNumber(row[vi]);
    if (value === null || value <= 0) {
      skipped++;
      continue;
    }
    const name = categoryLabel(row[ai], cols[ai]);
    const g = groups.get(name) ?? { name, raw: row[ai], value: 0, children: new Map() };
    g.value += value;
    if (bi !== undefined) {
      const childName = categoryLabel(row[bi], cols[bi]);
      const c = g.children.get(childName) ?? { name: childName, raw: row[bi], value: 0 };
      c.value += value;
      g.children.set(childName, c);
    }
    groups.set(name, g);
  }
  const points: PointValue[][] = [];
  const nodes = [...groups.values()]
    .sort((a, b) => b.value - a.value)
    .map((g) => {
      const parent: PointValue = { column: cols[ai], value: g.raw };
      const node: TreemapNode = { name: g.name, value: g.value, pointIndex: points.push([parent]) - 1 };
      if (bi !== undefined) {
        node.children = [...g.children.values()]
          .sort((a, b) => b.value - a.value)
          .map((c) => ({ name: c.name, value: c.value, pointIndex: points.push([parent, { column: cols[bi], value: c.raw }]) - 1 }));
      }
      return node;
    });
  return { nodes, points, skipped, valueColumn: empty.valueColumn };
}

interface TreePathParam {
  value: unknown;
  treePathInfo?: { name: string }[];
}

export function treemapOption(input: ChartInput, wells: ResolvedWells): EChartsOption {
  const { options, palette, result } = input;
  const tree = treemapTree(result, wells);
  const nested = wells.category.length > 1;
  const fmt = (v: unknown) => formatNumber(toNumber(v as CellValue), options.numberFormat, tree.valueColumn?.format);
  const data = tree.nodes.map((n, i) => {
    const color = seriesColor(n.name, i, options, palette);
    return { ...n, ...(color ? { itemStyle: { color } } : {}) };
  });
  return {
    animationDuration: 300,
    tooltip: {
      trigger: 'item',
      confine: true,
      formatter: (p: TreePathParam) => {
        const path = (p.treePathInfo ?? []).slice(1).map((x) => x.name);
        return `<strong>${escapeHtml(path.join(' · '))}</strong>: ${escapeHtml(fmt(p.value))}`;
      },
    },
    series: [
      {
        type: 'treemap',
        name: tree.valueColumn?.label ?? '',
        data,
        roam: false,
        nodeClick: false,
        breadcrumb: { show: false },
        left: 4,
        right: 4,
        top: 4,
        bottom: 4,
        label: {
          show: true,
          fontSize: 11,
          formatter: (p: { name: string; value: unknown }) => (options.dataLabels ? `${p.name}\n${fmt(p.value)}` : p.name),
        },
        upperLabel: { show: nested, height: 20, fontSize: 11 },
        levels: nested
          ? [{ itemStyle: { gapWidth: 2, borderWidth: 0 } }, { colorSaturation: [0.35, 0.55], itemStyle: { gapWidth: 1, borderColorSaturation: 0.6 } }]
          : [{ itemStyle: { gapWidth: 2, borderWidth: 0 } }],
      },
    ],
  } as unknown as EChartsOption;
}

/** The flat point list (by pointIndex) as the one series' points. */
export function treemapPointValues(input: ChartInput, wells: ResolvedWells): (PointValue[] | null)[][] {
  return [treemapTree(input.result, wells).points];
}

export function treemapNotes(input: ChartInput, wells: ResolvedWells): string[] {
  const skipped = treemapTree(input.result, wells).skipped;
  return skipped ? [`${skipped} row${skipped === 1 ? '' : 's'} with a zero, negative or empty value ${skipped === 1 ? 'is' : 'are'} not shown.`] : [];
}
